package com.example.docsportal.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bản cài đặt thật {@link EmbeddingService} gọi HTTP API (hỗ trợ Ollama bge-m3 hoặc OpenAI-compatible API).
 * Đọc model, URL, API key từ cấu hình/biến môi trường; hỗ trợ gọi theo lô, timeout và retry tối đa 3 lần.
 */
@Service
@ConditionalOnExpression("'${embedding.provider:fake}' == 'ollama' or '${embedding.provider:fake}' == 'openai'")
public class HttpEmbeddingService implements EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(HttpEmbeddingService.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MS = 500L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String provider;
    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final int dimension;
    private final int batchSize;
    private final Duration timeout;

    public HttpEmbeddingService(
            ObjectMapper objectMapper,
            @Value("${embedding.provider:ollama}") String provider,
            @Value("${embedding.base-url:http://localhost:11434}") String baseUrl,
            @Value("${embedding.model:bge-m3}") String model,
            @Value("${embedding.api-key:}") String apiKey,
            @Value("${embedding.dimension:1024}") int dimension,
            @Value("${embedding.batch-size:16}") int batchSize,
            @Value("${embedding.timeout-ms:15000}") long timeoutMs
    ) {
        this.objectMapper = objectMapper;
        this.provider = provider;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.model = model;
        this.apiKey = apiKey;
        this.dimension = dimension;
        this.batchSize = Math.max(1, batchSize);
        this.timeout = Duration.ofMillis(timeoutMs);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(this.timeout)
                .build();
    }

    @Override
    public float[] embed(String text) {
        List<float[]> results = embedBatch(List.of(text == null ? "" : text));
        return results.get(0);
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }

        List<float[]> allVectors = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i += batchSize) {
            int end = Math.min(i + batchSize, texts.size());
            List<String> subBatch = texts.subList(i, end);
            allVectors.addAll(callWithRetry(subBatch));
        }
        return allVectors;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    private List<float[]> callWithRetry(List<String> batch) {
        long backoffMs = INITIAL_BACKOFF_MS;
        Exception lastException = null;

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return executeRequest(batch);
            } catch (Exception e) {
                lastException = e;
                if (attempt == MAX_ATTEMPTS) {
                    break;
                }
                log.warn("Gọi embedding API thất bại (lần {}/{}), thử lại sau {} ms: {}",
                        attempt, MAX_ATTEMPTS, backoffMs, e.getMessage());
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Bị ngắt khi chờ retry embedding API", ie);
                }
                backoffMs *= 2;
            }
        }
        throw new IllegalStateException("Không thể gọi embedding API sau " + MAX_ATTEMPTS + " lần thử", lastException);
    }

    private List<float[]> executeRequest(List<String> batch) throws IOException, InterruptedException {
        boolean isOpenAi = "openai".equalsIgnoreCase(provider);
        String endpoint = isOpenAi ? baseUrl + "/v1/embeddings" : baseUrl + "/api/embed";
        String body = objectMapper.writeValueAsString(Map.of(
                "model", model,
                "input", batch
        ));

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));

        if (apiKey != null && !apiKey.isBlank()) {
            reqBuilder.header("Authorization", "Bearer " + apiKey);
        }

        HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Embedding API trả mã lỗi HTTP " + response.statusCode() + ": " + response.body());
        }

        JsonNode root = objectMapper.readTree(response.body());
        return isOpenAi ? parseOpenAiResponse(root, batch.size()) : parseOllamaResponse(root, batch.size());
    }

    private List<float[]> parseOllamaResponse(JsonNode root, int expectedCount) throws IOException {
        JsonNode embeddingsNode = root.path("embeddings");
        if (!embeddingsNode.isArray() || embeddingsNode.size() != expectedCount) {
            throw new IOException("Phản hồi Ollama /api/embed không hợp lệ: số vector không khớp");
        }
        List<float[]> vectors = new ArrayList<>(expectedCount);
        for (JsonNode vecNode : embeddingsNode) {
            vectors.add(toFloatArray(vecNode));
        }
        return vectors;
    }

    private List<float[]> parseOpenAiResponse(JsonNode root, int expectedCount) throws IOException {
        JsonNode dataNode = root.path("data");
        if (!dataNode.isArray() || dataNode.size() != expectedCount) {
            throw new IOException("Phản hồi OpenAI /v1/embeddings không hợp lệ: số vector không khớp");
        }
        List<float[]> vectors = new ArrayList<>(expectedCount);
        for (JsonNode item : dataNode) {
            vectors.add(toFloatArray(item.path("embedding")));
        }
        return vectors;
    }

    private float[] toFloatArray(JsonNode arrayNode) {
        float[] vec = new float[arrayNode.size()];
        for (int i = 0; i < arrayNode.size(); i++) {
            vec[i] = (float) arrayNode.get(i).asDouble();
        }
        return vec;
    }
}
