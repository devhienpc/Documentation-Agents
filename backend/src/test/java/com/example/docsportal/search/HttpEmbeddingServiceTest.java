package com.example.docsportal.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpEmbeddingServiceTest {
    private static final String MODEL = "gemini-embedding-001";
    private static final int DIMENSION = 768;

    private final ObjectMapper mapper = new ObjectMapper();
    private final AtomicReference<Request> received = new AtomicReference<>();
    private HttpServer server;
    private byte[] response;

    @BeforeEach
    void startServer() throws IOException {
        float[] first = new float[DIMENSION];
        float[] second = new float[DIMENSION];
        first[0] = 0.25f;
        second[0] = -0.75f;
        response = mapper.writeValueAsBytes(Map.of(
                "embeddings", List.of(Map.of("values", first), Map.of("values", second))));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                received.set(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("x-goog-api-key"),
                        exchange.getRequestHeaders().getFirst("Authorization"),
                        mapper.readTree(exchange.getRequestBody())));
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsGeminiBatchWithFallbackKeyAndParsesVectorsInOrder() {
        List<float[]> vectors = service(" ").embedBatch(List.of("Xác thực API", "Cập nhật tài liệu"));

        Request request = received.get();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1beta/models/" + MODEL + ":batchEmbedContents");
        assertThat(request.apiKey()).isEqualTo("llm-key");
        assertThat(request.authorization()).isNull();
        JsonNode requests = request.body().path("requests");
        assertThat(requests.size()).isEqualTo(2);
        assertThat(requests.get(0).path("model").asText()).isEqualTo("models/" + MODEL);
        assertThat(requests.get(0).path("outputDimensionality").asInt()).isEqualTo(DIMENSION);
        assertThat(requests.get(0).at("/content/parts/0/text").asText()).isEqualTo("Xác thực API");
        assertThat(requests.get(1).at("/content/parts/0/text").asText()).isEqualTo("Cập nhật tài liệu");
        assertThat(vectors).hasSize(2);
        assertThat(vectors.get(0)).hasSize(DIMENSION).startsWith(0.25f);
        assertThat(vectors.get(1)).hasSize(DIMENSION).startsWith(-0.75f);
    }

    @Test
    void prefersDedicatedEmbeddingKey() {
        service("embedding-key").embedBatch(List.of("first", "second"));

        assertThat(received.get().apiKey()).isEqualTo("embedding-key");
    }

    @Test
    void rejectsWrongVectorDimension() throws IOException {
        response = mapper.writeValueAsBytes(Map.of("embeddings", List.of(Map.of("values", List.of(0.25)))));

        assertThatThrownBy(() -> service("").embed("Xác thực API"))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("Phản hồi Gemini không hợp lệ: chiều vector phải là 768");
    }

    @Test
    void waitsForGeminiRetryInfoBeforeRetrying() {
        byte[] rateLimited = """
                {"error":{"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"0.8s"}]}}
                """.getBytes(StandardCharsets.UTF_8);
        AtomicLong rateLimitedAt = new AtomicLong();
        AtomicLong retriedAt = new AtomicLong();
        server.createContext("/v1beta/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                if (rateLimitedAt.compareAndSet(0, System.nanoTime())) {
                    exchange.sendResponseHeaders(429, rateLimited.length);
                    exchange.getResponseBody().write(rateLimited);
                } else {
                    retriedAt.set(System.nanoTime());
                    exchange.sendResponseHeaders(200, response.length);
                    exchange.getResponseBody().write(response);
                }
            }
        });

        assertThat(service("").embedBatch(List.of("first", "second"))).hasSize(2);
        assertThat(retriedAt.get() - rateLimitedAt.get()).isGreaterThanOrEqualTo(Duration.ofMillis(800).toNanos());
    }

    @Test
    void returnsVietnameseQuotaErrorWithoutRetryingWhenWaitIsTooLong() {
        byte[] rateLimited = """
                {"error":{"message":"Raw upstream error","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"53306s"}]}}
                """.getBytes(StandardCharsets.UTF_8);
        AtomicInteger attempts = new AtomicInteger();
        server.createContext("/v1beta/", exchange -> {
            try (exchange) {
                attempts.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(429, rateLimited.length);
                exchange.getResponseBody().write(rateLimited);
            }
        });

        assertThatThrownBy(() -> service("").embed("Xác thực API"))
                .isInstanceOf(EmbeddingQuotaException.class)
                .hasMessage("Dịch vụ Gemini đã chạm giới hạn sử dụng embedding. Vui lòng thử lại sau 53306 giây.");
        assertThat(attempts.get()).isEqualTo(1);
    }

    private HttpEmbeddingService service(String apiKey) {
        return new HttpEmbeddingService(mapper, "gemini",
                "http://127.0.0.1:" + server.getAddress().getPort(), MODEL, apiKey, "llm-key",
                DIMENSION, 16, 2_000, 0, 3);
    }

    private record Request(String method, String path, String apiKey, String authorization, JsonNode body) {
    }
}
