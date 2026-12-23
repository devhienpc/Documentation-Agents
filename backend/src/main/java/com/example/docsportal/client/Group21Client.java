package com.example.docsportal.client;

import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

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
        this.restClient = restClientBuilder
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        this.pollInterval = Duration.ofMillis(4000L);
        this.pollTimeout = Duration.ofMillis(Math.max(pollInterval.toMillis(), pollTimeoutMs));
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
                if (status == 400) {
                    logHttpError("POST /api/v1/docs/analyze", ex);
                    throw ex; // 400: không thử lại
                }
                if (status == 401) {
                    throw new Group21ConfigException("Lỗi xác thực");
                }
                if (status == 403 && !retriedWithoutGranularity && currentRequest.granularity() != null) {
                    retriedWithoutGranularity = true;
                    currentRequest = currentRequest.withoutGranularity();
                    log.warn("Group 2.1 trả 403, bỏ granularity và gửi lại");
                    continue;
                }
                if ((status == 429 || status == 503) && attempt < MAX_RETRIES) {
                    sleepRetryAfter(ex.getResponseHeaders(), attempt);
                    continue;
                }
                logHttpError("POST /api/v1/docs/analyze", ex);
                throw ex;
            }
        }
        throw new IllegalStateException("Vượt quá số lần thử lại");
    }

    public JobResult getJob(String jobId) {
        validateApiKeyConfigured();
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                return restClient.get()
                        .uri("/api/v1/docs/jobs/{id}", jobId)
                        .header(API_KEY_HEADER, apiKey)
                        .retrieve()
                        .body(JobResult.class);
            } catch (RestClientResponseException ex) {
                int status = ex.getStatusCode().value();
                if (status == 400) {
                    logHttpError("GET /api/v1/docs/jobs/" + jobId, ex);
                    throw ex;
                }
                if (status == 401) {
                    throw new Group21ConfigException("Lỗi xác thực");
                }
                if ((status == 429 || status == 503) && attempt < MAX_RETRIES) {
                    sleepRetryAfter(ex.getResponseHeaders(), attempt);
                    continue;
                }
                logHttpError("GET /api/v1/docs/jobs/" + jobId, ex);
                throw ex;
            }
        }
        throw new IllegalStateException("Vượt quá số lần thử lại");
    }

    // Polling mỗi 4s; khi gặp done/completed thì trả ngay
    public JobResult pollUntilDone(String jobId) throws TimeoutException, InterruptedException {
        Instant deadline = Instant.now().plus(pollTimeout);

        while (true) {
            JobResult current = getJob(jobId);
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
            }
            if (!Instant.now().plus(pollInterval).isBefore(deadline)) {
                throw new TimeoutException("Hết thời gian chờ polling job, jobId=" + jobId);
            }
            Thread.sleep(pollInterval.toMillis());
        }
    }

    private void sleepRetryAfter(HttpHeaders headers, int attempt) {
        long delayMs = 4000L * (attempt + 1);
        if (headers != null) {
            String retryAfter = headers.getFirst(HttpHeaders.RETRY_AFTER);
            if (retryAfter != null && !retryAfter.isBlank()) {
                try {
                    long seconds = Long.parseLong(retryAfter.trim());
                    delayMs = Math.max(1000L, seconds * 1000L);
                } catch (NumberFormatException ignored) {
                    // Nếu là HTTP-date hoặc định dạng khác thì giữ backoff mặc định
                }
            }
        }
        log.warn("Group 2.1 yêu cầu thử lại, chờ {} ms", delayMs);
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Bị ngắt khi chờ Retry-After", ie);
        }
    }

    private void validateApiKeyConfigured() {
        if (apiKey.isBlank()) {
            throw new Group21ConfigException("Thiếu cấu hình GROUP21_API_KEY");
        }
    }

    private void logHttpError(String endpoint, RestClientResponseException ex) {
        HttpStatusCode status = ex.getStatusCode();
        log.warn("Group 2.1 lỗi tại {} -> status={}", endpoint, status.value());
    }
}