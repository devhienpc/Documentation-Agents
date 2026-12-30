package com.example.docsportal.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeoutException;

@Component
public class GeminiLLMClient implements LLMClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiLLMClient.class);
    public static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";
    public static final int DEFAULT_TIMEOUT_SECONDS = 30;
    public static final int MAX_RETRIES = 2;
    public static final int HARD_MAX_RETRIES = 5;
    private static final int MAX_RETRY_DELAY_SECONDS = 30;
    private static final long BASE_RETRY_DELAY_MS = 2000L;
    private static final String PLACEHOLDER_API_KEY = "your-llm-api-key-here";

    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final int maxRetries;
    private final Sleeper sleeper;

    @Autowired
    public GeminiLLMClient(
            ObjectMapper objectMapper,
            @Value("${llm.api-key:}") String apiKey,
            @Value("${llm.model:" + DEFAULT_GEMINI_MODEL + "}") String model,
            @Value("${llm.timeout-seconds:" + DEFAULT_TIMEOUT_SECONDS + "}") int timeoutSeconds,
            @Value("${llm.max-retries:" + MAX_RETRIES + "}") int maxRetries
    ) {
        this(objectMapper, buildRestClient(sanitizeTimeout(timeoutSeconds)), apiKey, model,
                timeoutSeconds, maxRetries, Thread::sleep);
    }

    /**
     * Constructor tương thích ngược cho các CLI runner và bài kiểm thử hiện có.
     */
    public GeminiLLMClient(ObjectMapper objectMapper, String apiKey, String model) {
        this(objectMapper, apiKey, model, DEFAULT_TIMEOUT_SECONDS, MAX_RETRIES);
    }

    /**
     * Constructor package-private phục vụ unit test (tiêm RestClient và Sleeper giả lập).
     */
    GeminiLLMClient(
            ObjectMapper objectMapper,
            RestClient restClient,
            String apiKey,
            String model,
            int timeoutSeconds,
            int maxRetries,
            Sleeper sleeper
    ) {
        this.objectMapper = objectMapper;
        this.restClient = restClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = normalizeGeminiModel(model);
        this.timeoutSeconds = sanitizeTimeout(timeoutSeconds);
        this.maxRetries = sanitizeMaxRetries(maxRetries);
        this.sleeper = sleeper != null ? sleeper : Thread::sleep;
    }

    private static RestClient buildRestClient(int timeoutSec) {
        Duration timeout = Duration.ofSeconds(timeoutSec);
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);
        return RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .requestFactory(requestFactory)
                .build();
    }

    private static int sanitizeTimeout(int configured) {
        return configured <= 0 ? DEFAULT_TIMEOUT_SECONDS : configured;
    }

    private static int sanitizeMaxRetries(int configured) {
        if (configured < 0) {
            return 0;
        }
        return Math.min(configured, HARD_MAX_RETRIES);
    }

    private static String normalizeGeminiModel(String configuredModel) {
        if (configuredModel == null || configuredModel.isBlank()) {
            return DEFAULT_GEMINI_MODEL;
        }
        String trimmed = configuredModel.trim();
        if (trimmed.toLowerCase(Locale.ROOT).startsWith("gpt-")) {
            log.warn("Cấu hình LLM_MODEL='{}' là tên model OpenAI nhưng hệ thống đang dùng GeminiLLMClient; tự động chuyển sang '{}'.",
                    trimmed, DEFAULT_GEMINI_MODEL);
            return DEFAULT_GEMINI_MODEL;
        }
        return trimmed;
    }

    @Override
    public String modelName() {
        return model;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    @Override
    public String chat(String systemPrompt, String userMessage) {
        return chatWithUsage(systemPrompt, userMessage).text();
    }

    @Override
    public ChatResult chatWithUsage(String systemPrompt, String userMessage) {
        if (apiKey.isBlank() || PLACEHOLDER_API_KEY.equalsIgnoreCase(apiKey)) {
            throw LLMException.unavailable(
                    "Chưa cấu hình khóa API hợp lệ cho dịch vụ AI. Vui lòng thiết lập biến môi trường LLM_API_KEY rồi khởi động lại Backend.",
                    null
            );
        }

        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", userMessage)))),
                "generationConfig", Map.of(
                        "temperature", 0.1,
                        "responseMimeType", "application/json"
                )
        );

        int maxAttempts = maxRetries + 1;
        String raw = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                raw = restClient.post()
                        .uri("/models/{model}:generateContent", model)
                        .header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(String.class);
                break;
            } catch (RestClientResponseException e) {
                int code = e.getStatusCode().value();
                Integer retryAfterSec = parseRetryAfterSeconds(e.getResponseHeaders());

                if ((code == 429 || code == 503) && attempt < maxAttempts) {
                    long delayMs = computeBackoffMs(attempt, retryAfterSec);
                    log.warn("Gemini API trả HTTP {} (lần {}/{}), thử lại sau {}ms.",
                            code, attempt, maxAttempts, delayMs);
                    sleepBeforeRetry(delayMs, code == 429 ? LLMErrorCode.RATE_LIMITED : LLMErrorCode.LLM_UNAVAILABLE);
                    continue;
                }

                if (code == 429) {
                    throw LLMException.rateLimited(retryAfterSec, e);
                }
                if (code == 503) {
                    throw LLMException.unavailable(
                            "Dịch vụ AI tạm thời quá tải hoặc không khả dụng (HTTP 503). Vui lòng thử lại sau.", e
                    );
                }
                if (code == 408 || code == 504) {
                    if (attempt < maxAttempts) {
                        long delayMs = computeBackoffMs(attempt, null);
                        log.warn("Gemini API timeout HTTP {} (lần {}/{}), thử lại sau {}ms.",
                                code, attempt, maxAttempts, delayMs);
                        sleepBeforeRetry(delayMs, LLMErrorCode.LLM_TIMEOUT);
                        continue;
                    }
                    throw LLMException.timeout(
                            "Dịch vụ AI phản hồi quá thời gian chờ (HTTP " + code + "). Vui lòng thử lại.", e
                    );
                }

                // Không retry các lỗi 400/401/403/404 và tuyệt đối không ánh xạ thành 400 Bad Request
                log.warn("Gemini API trả lỗi không retry (HTTP {}, model='{}').", code, model);
                throw LLMException.unavailable(
                        "Không thể gọi dịch vụ AI (HTTP " + code + "). Vui lòng kiểm tra cấu hình dịch vụ AI hoặc thử lại sau.", e
                );
            } catch (ResourceAccessException e) {
                if (isTimeoutCause(e)) {
                    if (attempt < maxAttempts) {
                        long delayMs = computeBackoffMs(attempt, null);
                        log.warn("Gọi Gemini API bị quá thời gian chờ (lần {}/{}), thử lại sau {}ms.",
                                attempt, maxAttempts, delayMs);
                        sleepBeforeRetry(delayMs, LLMErrorCode.LLM_TIMEOUT);
                        continue;
                    }
                    throw LLMException.timeout(
                            "Dịch vụ AI phản hồi quá thời gian chờ (" + timeoutSeconds + " giây). Vui lòng thử lại.", e
                    );
                }
                log.warn("Không thể kết nối tới Gemini API: {}", e.getMessage());
                throw LLMException.unavailable(
                        "Không kết nối được dịch vụ AI. Vui lòng kiểm tra kết nối mạng của máy chủ và thử lại.", e
                );
            } catch (RestClientException e) {
                if (isTimeoutCause(e)) {
                    if (attempt < maxAttempts) {
                        long delayMs = computeBackoffMs(attempt, null);
                        sleepBeforeRetry(delayMs, LLMErrorCode.LLM_TIMEOUT);
                        continue;
                    }
                    throw LLMException.timeout(
                            "Dịch vụ AI phản hồi quá thời gian chờ (" + timeoutSeconds + " giây). Vui lòng thử lại.", e
                    );
                }
                log.warn("Lỗi client khi gọi Gemini API: {}", e.getMessage());
                throw LLMException.unavailable(
                        "Không kết nối được dịch vụ AI lúc này. Vui lòng thử lại sau.", e
                );
            }
        }

        if (raw == null || raw.isBlank()) {
            throw LLMException.badOutput("Dịch vụ AI trả về phản hồi rỗng.", null);
        }

        try {
            JsonNode root = objectMapper.readTree(raw);
            JsonNode textNode = root.path("candidates").path(0)
                    .path("content").path("parts").path(0)
                    .path("text");
            if (textNode.isMissingNode() || textNode.isNull()) {
                throw LLMException.badOutput("Dịch vụ AI trả về cấu trúc JSON không chứa nội dung phản hồi.", null);
            }
            String text = textNode.asText("");
            JsonNode usage = root.path("usageMetadata");
            return new ChatResult(text, new UsageMetadata(
                    usage.path("promptTokenCount").asInt(0),
                    usage.path("candidatesTokenCount").asInt(0),
                    usage.path("totalTokenCount").asInt(0)
            ));
        } catch (LLMException e) {
            throw e;
        } catch (Exception e) {
            throw LLMException.badOutput("Dịch vụ AI trả về phản hồi sai định dạng JSON.", e);
        }
    }

    private long computeBackoffMs(int attempt, Integer retryAfterSec) {
        if (retryAfterSec != null && retryAfterSec > 0) {
            return Math.min(retryAfterSec, MAX_RETRY_DELAY_SECONDS) * 1000L;
        }
        return Math.min(BASE_RETRY_DELAY_MS * attempt, MAX_RETRY_DELAY_SECONDS * 1000L);
    }

    private void sleepBeforeRetry(long delayMs, LLMErrorCode codeOnInterrupt) {
        if (delayMs <= 0) {
            return;
        }
        try {
            sleeper.sleep(delayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new LLMException(codeOnInterrupt, "Đã dừng chờ thử lại dịch vụ AI do yêu cầu bị gián đoạn.", ie);
        }
    }

    static boolean isTimeoutCause(Throwable throwable) {
        Throwable cur = throwable;
        while (cur != null) {
            if (cur instanceof TimeoutException
                    || cur instanceof SocketTimeoutException
                    || cur instanceof HttpTimeoutException) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null && msg.toLowerCase(Locale.ROOT).contains("timed out")) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    static Integer parseRetryAfterSeconds(HttpHeaders headers) {
        if (headers == null) {
            return null;
        }
        String value = headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        try {
            int seconds = Integer.parseInt(trimmed);
            return seconds > 0 ? seconds : null;
        } catch (NumberFormatException ignored) {
            try {
                ZonedDateTime target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
                long diff = Duration.between(ZonedDateTime.now(), target).getSeconds();
                return diff > 0 ? (int) Math.min(diff, Integer.MAX_VALUE) : null;
            } catch (DateTimeParseException ignoredAgain) {
                return null;
            }
        }
    }
}
