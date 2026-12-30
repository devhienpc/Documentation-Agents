package com.example.docsportal.client;

import com.example.docsportal.client.UpstreamFailure.Kind;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

@Component
public class Group21Client {

    private static final Logger log = LoggerFactory.getLogger(Group21Client.class);
    private static final String API_KEY_HEADER = "X-API-Key";
    private static final int MAX_RETRIES = 3;

    private final RestClient restClient;
    private final String baseUrl;
    private final String apiKey;
    private final Duration pollInterval;
    private final Duration pollTimeout;

    public Group21Client(
            RestClient.Builder restClientBuilder,
            @Value("${group21.base-url:http://localhost:3000}") String baseUrl,
            @Value("${group21.api-key:}") String apiKey,
            @Value("${group21.poll-interval-ms:4000}") long pollIntervalMs,
            @Value("${group21.poll-timeout-ms:120000}") long pollTimeoutMs
    ) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.pollInterval = Duration.ofMillis(Math.max(1L, pollIntervalMs));
        this.pollTimeout = Duration.ofMillis(Math.max(pollInterval.toMillis(), pollTimeoutMs));
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(minimum(pollTimeout, Duration.ofSeconds(10)));
        factory.setReadTimeout(minimum(pollTimeout, Duration.ofSeconds(30)));
        this.restClient = restClientBuilder.clone()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    public boolean checkHealth() {
        try {
            restClient.get().uri("/health").retrieve().toBodilessEntity();
            return true;
        } catch (Exception ex) {
            log.warn("Group 2.1 /health không khả dụng tại {} ({})", baseUrl, ex.getClass().getSimpleName());
            return false;
        }
    }

    public AnalyzeJobResponse startAnalyze(AnalyzeRequest request) {
        validateApiKeyConfigured();
        Instant deadline = Instant.now().plus(pollTimeout);
        AnalyzeRequest currentRequest = request;
        boolean retriedWithoutGranularity = false;

        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                AnalyzeJobResponse response = restClient.post()
                        .uri("/api/v1/docs/analyze")
                        .header(API_KEY_HEADER, apiKey)
                        .body(currentRequest)
                        .retrieve()
                        .body(AnalyzeJobResponse.class);

                if (response != null && response.isDeduplicated()) {
                    log.info("Group 2.1 trả 202 deduplicated=true cho jobId={}", response.jobId());
                }
                return response;
            } catch (RestClientResponseException ex) {
                int status = ex.getStatusCode().value();
                if (status == 403 && !retriedWithoutGranularity && currentRequest.granularity() != null) {
                    retriedWithoutGranularity = true;
                    attempt--;
                    currentRequest = currentRequest.withoutGranularity();
                    log.warn("Group 2.1 trả 403, bỏ granularity và gửi lại");
                    continue;
                }
                if (!waitBeforeRetry(ex, attempt, deadline)) {
                    throw mapHttpFailure(ex);
                }
            } catch (RestClientException ex) {
                throw mapClientFailure(ex);
            }
        }
        throw new UpstreamFailure(Kind.GROUP21_UNAVAILABLE, "Vượt quá số lần thử lại", null);
    }

    public JobResult getJob(String jobId) {
        return getJob(jobId, Instant.now().plus(pollTimeout));
    }

    private JobResult getJob(String jobId, Instant deadline) {
        validateApiKeyConfigured();
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                return restClient.get()
                        .uri("/api/v1/docs/jobs/{id}", jobId)
                        .header(API_KEY_HEADER, apiKey)
                        .retrieve()
                        .body(JobResult.class);
            } catch (RestClientResponseException ex) {
                if (!waitBeforeRetry(ex, attempt, deadline)) {
                    throw mapHttpFailure(ex);
                }
            } catch (RestClientException ex) {
                throw mapClientFailure(ex);
            }
        }
        throw new UpstreamFailure(Kind.GROUP21_UNAVAILABLE, "Vượt quá số lần thử lại", null);
    }

    // Trả ngay khi job vào trạng thái kết thúc.
    public JobResult pollUntilDone(String jobId) throws TimeoutException, InterruptedException {
        return pollUntilDone(jobId, result -> {});
    }

    public JobResult pollUntilDone(String jobId, Consumer<JobResult> onProgress)
            throws TimeoutException, InterruptedException {
        Instant deadline = Instant.now().plus(pollTimeout);

        while (true) {
            JobResult current = getJob(jobId, deadline);
            if (current != null && current.status() != null) {
                String normalized = current.status().trim().toLowerCase(Locale.ROOT);
                if ("done".equals(normalized) || "completed".equals(normalized)) {
                    return current;
                }
                if ("failed".equals(normalized) || "error".equals(normalized)) {
                    String code = current.error() != null ? current.error().code() : "UPSTREAM_FAILED";
                    String msg = current.error() != null ? current.error().message() : "Job phân tích thất bại";
                    throw new Group21JobFailedException(jobId, code, msg);
                }
                onProgress.accept(current);
            }
            if (!Instant.now().plus(pollInterval).isBefore(deadline)) {
                throw new UpstreamFailure(Kind.GROUP21_TIMEOUT, "Hết thời gian chờ polling job", null);
            }
            Thread.sleep(pollInterval.toMillis());
        }
    }

    private boolean waitBeforeRetry(RestClientResponseException ex, int attempt, Instant deadline) {
        int status = ex.getStatusCode().value();
        if ((status != 429 && status != 503) || attempt >= MAX_RETRIES) {
            return false;
        }
        Instant now = Instant.now();
        RetryAfter retryAfter = readRetryAfter(ex.getResponseHeaders(), now);
        Duration delay = retryAfter == null ? Duration.ofSeconds(4L * (attempt + 1)) : retryAfter.delay();
        if (delay.compareTo(Duration.between(now, deadline)) >= 0) {
            return false;
        }

        log.warn("Group 2.1 trả {}, thử lại sau {} ms", status, delay.toMillis());
        try {
            Thread.sleep(delay.toMillis());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new UpstreamFailure(Kind.GROUP21_UNAVAILABLE, "Chờ retry Nhóm 2.1 bị gián đoạn", interrupted);
        }
        return true;
    }

    private UpstreamFailure mapHttpFailure(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        if (status == 401 || status == 403) {
            return new Group21ConfigException("Nhóm 2.1 từ chối thông tin xác thực hoặc quyền truy cập", ex);
        }
        Kind kind = switch (status) {
            case 429 -> Kind.RATE_LIMITED;
            case 408, 504 -> Kind.GROUP21_TIMEOUT;
            default -> Kind.GROUP21_UNAVAILABLE;
        };
        RetryAfter retryAfter = status == 429 || status == 503
                ? readRetryAfter(ex.getResponseHeaders(), Instant.now()) : null;
        return new UpstreamFailure(kind, "Nhóm 2.1 trả HTTP " + status, ex,
                retryAfter == null ? null : retryAfter.header());
    }

    private UpstreamFailure mapClientFailure(RestClientException ex) {
        Kind kind = UpstreamFailure.isTimeout(ex) ? Kind.GROUP21_TIMEOUT : Kind.GROUP21_UNAVAILABLE;
        return new UpstreamFailure(kind, "Không gọi được dịch vụ Nhóm 2.1", ex);
    }

    private static RetryAfter readRetryAfter(HttpHeaders headers, Instant now) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null || value.isBlank()) {
            return null;
        }
        String header = value.trim();
        if (header.matches("[0-9]+")) {
            try {
                return new RetryAfter(header, Duration.ofSeconds(Long.parseLong(header)));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        try {
            Instant retryAt = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = retryAt.isAfter(now) ? Duration.between(now, retryAt) : Duration.ZERO;
            return new RetryAfter(header, delay);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private record RetryAfter(String header, Duration delay) {}

    private static Duration minimum(Duration first, Duration second) {
        return first.compareTo(second) < 0 ? first : second;
    }

    private void validateApiKeyConfigured() {
        if (apiKey.isBlank()) {
            throw new Group21ConfigException("Thiếu cấu hình GROUP21_API_KEY");
        }
    }

}
