package com.example.docsportal.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class GeminiLLMClient implements LLMClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiLLMClient.class);
    public static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite";
    public static final int MAX_RETRIES = 2;
    private static final int MAX_ATTEMPTS = MAX_RETRIES + 1;
    private static final String PLACEHOLDER_API_KEY = "your-llm-api-key-here";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;

    public GeminiLLMClient(
            ObjectMapper objectMapper,
            @Value("${llm.api-key:}") String apiKey,
            @Value("${llm.model:" + DEFAULT_GEMINI_MODEL + "}") String model
    ) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = normalizeGeminiModel(model);
        this.restClient = RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com/v1beta")
                .build();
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

    @Override
    public String chat(String systemPrompt, String userMessage) {
        return chatWithUsage(systemPrompt, userMessage).text();
    }

    @Override
    public ChatResult chatWithUsage(String systemPrompt, String userMessage) {
        if (apiKey.isBlank() || PLACEHOLDER_API_KEY.equalsIgnoreCase(apiKey)) {
            throw new IllegalStateException(
                    "Chưa cấu hình Gemini API Key hợp lệ: hãy mở file .env, điền khóa Gemini thật vào LLM_API_KEY rồi khởi động lại Backend."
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

        String raw = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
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
                if ((code == 429 || code == 503) && attempt < MAX_ATTEMPTS) {
                    try {
                        Thread.sleep(15000L * attempt);
                        continue;
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Đã dừng chờ retry Gemini API do thread bị interrupt.", ie);
                    }
                }
                throw new IllegalStateException(
                        "Lỗi gọi Gemini API với model '" + model + "' (HTTP " + code + "): " + e.getResponseBodyAsString(), e
                );
            }
        }

        try {
            JsonNode root = objectMapper.readTree(raw);
            String text = root.path("candidates").path(0)
                    .path("content").path("parts").path(0)
                    .path("text").asText("");
            JsonNode usage = root.path("usageMetadata");
            return new ChatResult(text, new UsageMetadata(
                    usage.path("promptTokenCount").asInt(0),
                    usage.path("candidatesTokenCount").asInt(0),
                    usage.path("totalTokenCount").asInt(0)
            ));
        } catch (Exception e) {
            throw new IllegalStateException("Lỗi đọc phản hồi Gemini: " + raw, e);
        }
    }
}
