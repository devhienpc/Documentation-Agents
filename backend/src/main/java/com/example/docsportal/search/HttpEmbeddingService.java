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
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// Gọi HTTP API của Gemini, Ollama hoặc OpenAI-compatible theo lô, có timeout và retry.
@Service
@ConditionalOnExpression("'${embedding.provider:fake}' == 'ollama' or '${embedding.provider:fake}' == 'openai' "
        + "or '${embedding.provider:fake}' == 'gemini'")
public class HttpEmbeddingService implements EmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(HttpEmbeddingService.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MS = 500L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final boolean gemini;
    private final boolean openAi;
    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final int dimension;
    private final int batchSize;
    private final Duration timeout;
    private final long nanosPerGeminiInput;
    private final Duration maxGeminiRetryDelay;
    private long nextGeminiRequestNanos = System.nanoTime();

    public HttpEmbeddingService(
            ObjectMapper objectMapper,
            @Value("${embedding.provider:ollama}") String provider,
            @Value("${embedding.base-url:}") String baseUrl,
            @Value("${embedding.model:}") String model,
            @Value("${embedding.api-key:}") String apiKey,
            @Value("${llm.api-key:}") String fallbackLlmApiKey,
            @Value("${embedding.dimension:1024}") int dimension,
            @Value("${embedding.batch-size:16}") int batchSize,
            @Value("${embedding.timeout-ms:15000}") long timeoutMs,
            @Value("${embedding.gemini-inputs-per-minute:0}") int geminiInputsPerMinute,
            @Value("${embedding.gemini-max-retry-delay-seconds:3}") long geminiMaxRetryDelaySeconds
    ) {
        this.objectMapper = objectMapper;
        this.gemini = "gemini".equalsIgnoreCase(provider);
        this.openAi = "openai".equalsIgnoreCase(provider);
        String resolvedBaseUrl = baseUrl.isBlank()
                ? (gemini ? "https://generativelanguage.googleapis.com" : "http://localhost:11434")
                : baseUrl;
        this.baseUrl = resolvedBaseUrl.endsWith("/")
                ? resolvedBaseUrl.substring(0, resolvedBaseUrl.length() - 1) : resolvedBaseUrl;
        this.model = model.isBlank() ? (gemini ? "gemini-embedding-001" : "bge-m3") : model;
        this.apiKey = gemini && (apiKey == null || apiKey.isBlank()) ? fallbackLlmApiKey : apiKey;
        this.dimension = dimension;
        this.batchSize = Math.max(1, gemini && geminiInputsPerMinute > 0
                ? Math.min(batchSize, geminiInputsPerMinute)
                : batchSize);
        this.nanosPerGeminiInput = gemini && geminiInputsPerMinute > 0
                ? Duration.ofMinutes(1).toNanos() / geminiInputsPerMinute
                : 0;
        this.maxGeminiRetryDelay = Duration.ofSeconds(geminiMaxRetryDelaySeconds);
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
                if (nanosPerGeminiInput > 0) {
                    awaitGeminiRequestSlot(batch.size());
                }
                return executeRequest(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Bị ngắt khi gọi embedding API", e);
            } catch (Exception e) {
                if (e instanceof EmbeddingQuotaException quota
                        && (attempt == MAX_ATTEMPTS || quota.retryDelay().compareTo(maxGeminiRetryDelay) > 0)) {
                    log.warn("Gemini HTTP 429: dừng thử lại embedding ở lần {}/{}. {}",
                            attempt, MAX_ATTEMPTS, quota.getMessage());
                    throw quota;
                }
                lastException = e;
                if (attempt == MAX_ATTEMPTS) {
                    break;
                }
                Duration delay = e instanceof EmbeddingQuotaException quota
                        ? quota.retryDelay()
                        : Duration.ofMillis(backoffMs);
                log.warn("Gọi embedding API thất bại (lần {}/{}), thử lại sau {} ms: {}",
                        attempt, MAX_ATTEMPTS, delay.toMillis(), e.getMessage());
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Bị ngắt khi chờ retry embedding API", ie);
                }
                backoffMs *= 2;
            }
        }
        throw new IllegalStateException("Không thể gọi embedding API sau " + MAX_ATTEMPTS + " lần thử", lastException);
    }

    private synchronized void awaitGeminiRequestSlot(int inputCount) throws InterruptedException {
        long waitNanos = nextGeminiRequestNanos - System.nanoTime();
        while (waitNanos > 0) {
            Thread.sleep(Duration.ofNanos(waitNanos));
            waitNanos = nextGeminiRequestNanos - System.nanoTime();
        }
        nextGeminiRequestNanos = System.nanoTime() + nanosPerGeminiInput * inputCount;
    }

    private List<float[]> executeRequest(List<String> batch) throws IOException, InterruptedException {
        String endpoint;
        Map<String, ?> payload;
        if (gemini) {
            String modelPath = model.startsWith("models/") ? model : "models/" + model;
            endpoint = baseUrl + "/v1beta/" + modelPath + ":batchEmbedContents";
            payload = Map.of("requests", batch.stream()
                    .map(text -> Map.of(
                            "model", modelPath,
                            "content", Map.of("parts", List.of(Map.of("text", text))),
                            "outputDimensionality", dimension))
                    .toList());
        } else {
            endpoint = baseUrl + (openAi ? "/v1/embeddings" : "/api/embed");
            payload = Map.of("model", model, "input", batch);
        }
        String body = objectMapper.writeValueAsString(payload);

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));

        if (apiKey != null && !apiKey.isBlank()) {
            if (gemini) {
                reqBuilder.header("x-goog-api-key", apiKey);
            } else {
                reqBuilder.header("Authorization", "Bearer " + apiKey);
            }
        }

        HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (gemini && response.statusCode() == 429) {
            throw new EmbeddingQuotaException(geminiRetryDelay(response));
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("Embedding API trả mã lỗi HTTP " + response.statusCode() + ": " + response.body());
        }

        JsonNode root = objectMapper.readTree(response.body());
        if (gemini) {
            return parseGeminiResponse(root, batch.size());
        }
        return openAi ? parseOpenAiResponse(root, batch.size()) : parseOllamaResponse(root, batch.size());
    }

    private Duration geminiRetryDelay(HttpResponse<String> response) {
        Duration delay = Duration.ZERO;
        String retryAfter = response.headers().firstValue("Retry-After").orElse("").trim();
        if (!retryAfter.isEmpty()) {
            try {
                delay = Duration.ofSeconds(Long.parseLong(retryAfter));
            } catch (NumberFormatException e) {
                try {
                    Instant retryAt = ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
                    delay = Duration.between(Instant.now(), retryAt);
                } catch (DateTimeParseException ignored) {
                    // Dùng RetryInfo nếu header không hợp lệ.
                }
            }
        }
        try {
            for (JsonNode detail : objectMapper.readTree(response.body()).path("error").path("details")) {
                String retryDelay = detail.path("retryDelay").asText();
                if ("type.googleapis.com/google.rpc.RetryInfo".equals(detail.path("@type").asText())
                        && retryDelay.endsWith("s")) {
                    Duration suggested = Duration.parse("PT" + retryDelay);
                    if (suggested.compareTo(delay) > 0) {
                        delay = suggested;
                    }
                }
            }
        } catch (IOException | DateTimeParseException ignored) {
            // Dùng Retry-After hoặc thời gian chờ mặc định nếu body không hợp lệ.
        }
        return delay.isPositive() ? delay : Duration.ofMinutes(1);
    }

    private List<float[]> parseGeminiResponse(JsonNode root, int expectedCount) throws IOException {
        JsonNode embeddings = root.path("embeddings");
        if (!embeddings.isArray() || embeddings.size() != expectedCount) {
            throw new IOException("Phản hồi Gemini không hợp lệ: số vector không khớp");
        }
        List<float[]> vectors = new ArrayList<>(expectedCount);
        for (JsonNode item : embeddings) {
            JsonNode values = item.path("values");
            if (!values.isArray() || values.size() != dimension) {
                throw new IOException("Phản hồi Gemini không hợp lệ: chiều vector phải là " + dimension);
            }
            for (JsonNode value : values) {
                if (!value.isNumber() || !Float.isFinite(value.floatValue())) {
                    throw new IOException("Phản hồi Gemini chứa giá trị vector không hợp lệ");
                }
            }
            vectors.add(toFloatArray(values));
        }
        return vectors;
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
