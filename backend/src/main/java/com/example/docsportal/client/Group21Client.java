package com.example.docsportal.client;

import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

// Client gọi API phân tích và polling kết quả từ dịch vụ
@Component
public class Group21Client {

    private static final String API_KEY_HEADER = "X-API-Key";

    private final RestClient restClient;
    private final String apiKey;
    private final Duration pollInterval;
    private final Duration pollTimeout;

    public Group21Client(
            RestClient.Builder restClientBuilder,
            @Value("${group21.base-url:http://localhost:3000}") String baseUrl,
            @Value("${group21.api-key:mock-api-key-example}") String apiKey,
            @Value("${group21.poll-interval-ms:4000}") long pollIntervalMs,
            @Value("${group21.poll-timeout-ms:120000}") long pollTimeoutMs
    ) {
        this.restClient = restClientBuilder
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        this.apiKey = apiKey;
        long clampedIntervalMs = Math.max(3000L, Math.min(5000L, pollIntervalMs));
        this.pollInterval = Duration.ofMillis(clampedIntervalMs);
        this.pollTimeout = Duration.ofMillis(Math.max(5000L, pollTimeoutMs));
    }

    // Gửi yêu cầu phân tích repo và trả về thông tin job khởi tạo.
    public AnalyzeJobResponse startAnalyze(AnalyzeRequest request) {
        return restClient.post()
                .uri("/api/v1/docs/analyze")
                .header(API_KEY_HEADER, apiKey)
                .body(request)
                .retrieve()
                .body(AnalyzeJobResponse.class);
    }

    // Lấy trạng thái/kết quả hiện tại của một job theo jobId.
    public JobResult getJob(String jobId) {
        return restClient.get()
                .uri("/api/v1/docs/jobs/{id}", jobId)
                .header(API_KEY_HEADER, apiKey)
                .retrieve()
                .body(JobResult.class);
    }

    // Polling job mỗi 3-5 giây cho đến khi hoàn tất (done/completed) hoặc lỗi/timeout.
    public JobResult pollUntilDone(String jobId) throws TimeoutException, InterruptedException {
        Instant deadline = Instant.now().plus(pollTimeout);

        while (Instant.now().isBefore(deadline)) {
            JobResult current = getJob(jobId);
            if (current != null && current.status() != null) {
                String normalized = current.status().trim().toLowerCase(Locale.ROOT);
                if ("done".equals(normalized) || "completed".equals(normalized)) {
                    return current;
                }
                if ("failed".equals(normalized) || "error".equals(normalized)) {
                    throw new IllegalStateException("Job phân tích thất bại, jobId=" + jobId);
                }
            }
            Thread.sleep(pollInterval.toMillis());
        }

        throw new TimeoutException("Hết thời gian chờ polling job, jobId=" + jobId);
    }
}