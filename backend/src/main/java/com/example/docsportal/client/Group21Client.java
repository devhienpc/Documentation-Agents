package com.example.docsportal.client;

import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class Group21Client {

    private static final Logger log = LoggerFactory.getLogger(Group21Client.class);
    private static final int MAX_RETRIES = 3;

    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String apiKey;
    private final Duration pollInterval;
    private final Duration pollTimeout;
    private final Duration requestTimeout;

    public Group21Client(
            ObjectMapper mapper,
            @Value("${group21.base-url:}") String baseUrl,
            @Value("${group21.api-key:}") String apiKey,
            @Value("${group21.poll-interval-ms:4000}") long pollIntervalMs,
            @Value("${group21.poll-timeout-ms:120000}") long pollTimeoutMs,
            @Value("${group21.request-timeout-ms:15000}") long requestTimeoutMs
    ) {
        this.mapper = mapper;
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.pollInterval = Duration.ofMillis(Math.max(1, pollIntervalMs));
        this.pollTimeout = Duration.ofMillis(Math.max(1, pollTimeoutMs));
        this.requestTimeout = Duration.ofMillis(Math.max(1, requestTimeoutMs));
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(requestTimeout)
                .build();
    }

    public boolean checkHealth() {
        try {
            validateBaseUrl();
            long deadline = deadline(requestTimeout);
            var response = request("/health", null, false, deadline);
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                return true;
            }
            log.warn("Group 2.1 health check returned HTTP {}", response.statusCode());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.warn("Group 2.1 /health unavailable ({})", ex.getClass().getSimpleName());
        }
        return false;
    }

    public AnalyzeJobResponse startAnalyze(AnalyzeRequest request) {
        validateConfiguration();
        long deadline = deadline(pollTimeout);
        AnalyzeRequest current = request;
        boolean removedGranularity = false;
        int retries = 0;

        try {
            while (true) {
                var response = request("/api/v1/docs/analyze", mapper.writeValueAsString(current), true, deadline);
                int status = response.statusCode();
                if (status == 202 || status == 200) {
                    AnalyzeJobResponse started = readResponse(response.body(), AnalyzeJobResponse.class);
                    if (started == null || started.jobId() == null || started.jobId().isBlank()) {
                        throw new Group21RequestException(502, "Group 2.1 returned no job_id");
                    }
                    if (started.isDeduplicated()) {
                        log.info("Group 2.1 returned a deduplicated analysis job");
                    }
                    return started;
                }
                if (status == 403 && !removedGranularity && current.granularity() != null) {
                    current = current.withoutGranularity();
                    removedGranularity = true;
                    log.info("Group 2.1 rejected granularity; retrying without that field");
                    continue;
                }
                if (isRetryable(status) && retries < MAX_RETRIES) {
                    waitForRetry(response, retries++, deadline);
                    continue;
                }
                throw httpFailure(status);
            }
        } catch (TimeoutException ex) {
            throw new Group21RequestException(504, "Timed out starting analysis at Group 2.1");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new Group21RequestException(503, "Analysis request interrupted");
        } catch (JsonProcessingException ex) {
            throw new Group21RequestException(502, "Could not encode analysis request");
        }
    }

    public JobResult getJob(String jobId) {
        validateConfiguration();
        try {
            return getJob(jobId, deadline(pollTimeout));
        } catch (TimeoutException ex) {
            throw new Group21RequestException(504, "Timed out reading Group 2.1 job");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new Group21RequestException(503, "Job request interrupted");
        }
    }

    private JobResult getJob(String jobId, long deadline) throws TimeoutException, InterruptedException {
        if (jobId == null || jobId.isBlank()) {
            throw new Group21RequestException(400, "Missing Group 2.1 job_id");
        }
        String path = "/api/v1/docs/jobs/" + URLEncoder.encode(jobId, StandardCharsets.UTF_8).replace("+", "%20");
        for (int retries = 0; ; retries++) {
            var response = request(path, null, true, deadline);
            int status = response.statusCode();
            if (status == 200) {
                JobResult result = readResponse(response.body(), JobResult.class);
                if (result == null || result.jobId() != null && !jobId.equals(result.jobId())) {
                    throw new Group21RequestException(502, "Group 2.1 returned the wrong job_id");
                }
                return result.withRawJson(response.body());
            }
            if (isRetryable(status) && retries < MAX_RETRIES) {
                waitForRetry(response, retries, deadline);
                continue;
            }
            throw httpFailure(status);
        }
    }

    // The deadline includes HTTP requests, polling sleeps and Retry-After waits.
    public JobResult pollUntilDone(String jobId) throws TimeoutException, InterruptedException {
        validateConfiguration();
        long deadline = deadline(pollTimeout);
        while (true) {
            JobResult result = getJob(jobId, deadline);
            String status = result.status() == null ? "" : result.status().trim().toLowerCase(Locale.ROOT);
            if ("done".equals(status) || "completed".equals(status)) {
                if (!jobId.equals(result.jobId())) {
                    throw new Group21RequestException(502, "Group 2.1 completed result is missing job_id");
                }
                return result;
            }
            if ("failed".equals(status) || "error".equals(status)) {
                String code = result.error() == null ? null : result.error().code();
                String message = result.error() == null ? null : result.error().message();
                throw new Group21JobFailedException(jobId,
                        code == null || code.isBlank() ? "UPSTREAM_FAILED" : redact(code),
                        message == null || message.isBlank() ? "Group 2.1 analysis failed" : redact(message));
            }
            sleepWithinDeadline(pollInterval, deadline);
        }
    }

    private HttpResponse<String> request(String path, String json, boolean authenticated, long deadline)
            throws TimeoutException, InterruptedException {
        Duration remaining = remaining(deadline);
        Duration timeout = remaining.compareTo(requestTimeout) < 0 ? remaining : requestTimeout;
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Accept", "application/json");
        if (authenticated) {
            builder.header("X-API-Key", apiKey);
        }
        if (json == null) {
            builder.GET();
        } else {
            builder.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json));
        }
        var pending = httpClient.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString());
        try {
            var response = pending.get(Math.max(1, timeout.toNanos()), TimeUnit.NANOSECONDS);
            remaining(deadline);
            return response;
        } catch (ExecutionException ex) {
            // Do not propagate upstream bodies or request headers into application logs.
            if (ex.getCause() instanceof java.net.http.HttpTimeoutException) {
                throw new TimeoutException("Group 2.1 request timed out");
            }
            throw new Group21RequestException(503, "Group 2.1 is unavailable");
        } finally {
            if (!pending.isDone()) {
                pending.cancel(true);
            }
        }
    }

    private <T> T readResponse(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new Group21RequestException(502, "Group 2.1 returned an invalid JSON response");
        }
    }

    private boolean isRetryable(int status) {
        return status == 429 || status == 503;
    }

    private RuntimeException httpFailure(int status) {
        log.warn("Group 2.1 returned HTTP {}", status);
        if (status == 401) {
            return new Group21ConfigException("Group 2.1 authentication failed. Check GROUP21_API_KEY");
        }
        if (status == 400) {
            return new Group21RequestException(400, "Group 2.1 rejected the analysis request (HTTP 400)");
        }
        if (isRetryable(status)) {
            return new Group21RequestException(503, "Group 2.1 is busy or unavailable. Retry later");
        }
        return new Group21RequestException(502, "Group 2.1 returned HTTP " + status);
    }

    private void waitForRetry(HttpResponse<String> response, int attempt, long deadline)
            throws TimeoutException, InterruptedException {
        Duration delay = Duration.ofSeconds(4L * (attempt + 1));
        String retryAfter = response.headers().firstValue("Retry-After").orElse("").trim();
        if (!retryAfter.isEmpty()) {
            try {
                delay = Duration.ofSeconds(Math.max(0, Long.parseLong(retryAfter)));
            } catch (NumberFormatException ex) {
                try {
                    delay = Duration.between(Instant.now(),
                            ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
                    if (delay.isNegative()) {
                        delay = Duration.ZERO;
                    }
                } catch (DateTimeParseException ignored) {
                    // Use the default backoff for an invalid Retry-After header.
                }
            }
        }
        sleepWithinDeadline(delay, deadline);
    }

    private long deadline(Duration timeout) {
        return System.nanoTime() + timeout.toNanos();
    }

    private Duration remaining(long deadline) throws TimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0) {
            throw new TimeoutException("Total Group 2.1 request deadline exceeded");
        }
        return Duration.ofNanos(nanos);
    }

    private void sleepWithinDeadline(Duration delay, long deadline) throws TimeoutException, InterruptedException {
        if (delay.compareTo(remaining(deadline)) >= 0) {
            throw new TimeoutException("Total Group 2.1 request deadline exceeded");
        }
        Thread.sleep(delay);
    }

    private void validateConfiguration() {
        validateBaseUrl();
        if (apiKey.isBlank()) {
            throw new Group21ConfigException("Missing GROUP21_API_KEY");
        }
    }

    private void validateBaseUrl() {
        try {
            URI uri = URI.create(baseUrl);
            if (uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null) {
                return;
            }
        } catch (IllegalArgumentException ignored) {
            // Report a configuration error without logging the configured URL.
        }
        throw new Group21ConfigException("Missing or invalid GROUP21_BASE_URL");
    }

    private String redact(String text) {
        return apiKey.isEmpty() ? text : text.replace(apiKey, "[redacted]");
    }
}
