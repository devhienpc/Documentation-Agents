package com.example.docsportal.client;

import com.example.docsportal.dto.AnalyzeRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.*;

class Group21ClientTest {

    private static final String KEY = "test-only-secret";
    private static final String JOB = "job-1";
    private static final String SHA = "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private final ObjectMapper mapper = new ObjectMapper();
    private final Queue<Reply> replies = new ArrayDeque<>();
    private final List<String> bodies = new ArrayList<>();
    private final List<String> keys = new ArrayList<>();
    private HttpServer server;
    private Group21Client client;

    private record Reply(int status, String body, String retryAfter) {}

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            synchronized (replies) {
                bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                keys.add(exchange.getRequestHeaders().getFirst("X-API-Key"));
                Reply reply = replies.poll();
                if (reply == null) {
                    reply = new Reply(500, "Unexpected request", null);
                }
                if (reply.retryAfter() != null) {
                    exchange.getResponseHeaders().set("Retry-After", reply.retryAfter());
                }
                byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(reply.status(), bytes.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(bytes);
                }
            }
        });
        server.start();
        client = client(5000);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private Group21Client client(long timeout) {
        return new Group21Client(mapper, "http://127.0.0.1:" + server.getAddress().getPort(),
                KEY, 10, timeout, 3000);
    }

    @Test
    void retriesWithoutGranularityAndHonorsBothRetryAfterFormats() throws Exception {
        enqueue(403, "{}", null);
        enqueue(429, "{}", "0");
        enqueue(503, "{}", "Wed, 21 Oct 2015 07:28:00 GMT");
        enqueue(202, """
                {"job_id":"job-1","status":"processing","deduplicated":true}
                """, null);

        var response = client.startAnalyze(new AnalyzeRequest("https://github.com/example/project", "main", SHA));

        assertTrue(response.isDeduplicated());
        assertEquals(JOB, response.jobId());
        assertEquals(4, bodies.size());
        assertEquals("node", mapper.readTree(bodies.getFirst()).get("granularity").asText());
        for (String body : bodies.subList(1, bodies.size())) {
            assertFalse(mapper.readTree(body).has("granularity"));
        }
        assertTrue(keys.stream().allMatch(KEY::equals));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401})
    void badRequestOrInvalidKeyDoesNotRetry(int status) {
        enqueue(status, "{\"message\":\"" + KEY + "\"}", null);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> client.startAnalyze(new AnalyzeRequest("https://github.com/example/project", "main", SHA)));

        assertEquals(1, bodies.size());
        assertFalse(ex.getMessage().contains(KEY));
        if (status == 401) {
            assertInstanceOf(Group21ConfigException.class, ex);
        } else {
            assertEquals(400, assertInstanceOf(Group21RequestException.class, ex).status());
        }
    }

    @Test
    void pollsUntilDoneOnceAndKeepsTheOriginalJson() throws Exception {
        enqueue(200, "{\"job_id\":\"job-1\",\"status\":\"processing\",\"progress\":25}", null);
        enqueue(429, "{}", "0");
        String raw = """
                {"job_id":"job-1","status":"done","commit_sha":"%s","progress":100,
                 "deduplicated":true,"future_field":"preserve me","documents":[
                    {"doc_id":"doc-1","mermaid_diagram":null,"specs":[]}
                 ],"code_map":[]}
                """.formatted(SHA);
        enqueue(200, raw, null);

        var result = client.pollUntilDone(JOB);

        assertEquals(3, bodies.size());
        assertEquals(raw, result.rawJson());
        assertEquals(100, result.progress());
        assertTrue(result.deduplicated());
        assertNull(result.documents().getFirst().mermaidDiagram());
        assertTrue(result.documents().getFirst().specs().isEmpty());
        assertFalse(mapper.writeValueAsString(result).contains("rawJson"));
    }

    @Test
    void failedHttp200ReturnsStructuredErrorWithoutLeakingKey() {
        enqueue(200, """
                {"status":"failed","error":{"code":"REPO_NOT_FOUND","message":"Failed %s"}}
                """.formatted(KEY), null);

        var ex = assertThrows(Group21JobFailedException.class, () -> client.pollUntilDone(JOB));

        assertEquals("REPO_NOT_FOUND", ex.errorCode());
        assertEquals("Failed [redacted]", ex.errorMessage());
        assertEquals(1, bodies.size());
    }

    @Test
    void retryAfterCannotExceedTotalPollingDeadline() {
        enqueue(503, "{}", "60");

        assertThrows(TimeoutException.class, () -> client(2000).pollUntilDone(JOB));
        assertEquals(1, bodies.size());
    }

    @Test
    void healthDoesNotSendTheApiKey() {
        enqueue(200, "{\"status\":\"ok\"}", null);
        assertTrue(client.checkHealth());
        assertNull(keys.getFirst());
    }

    private void enqueue(int status, String body, String retryAfter) {
        synchronized (replies) {
            replies.add(new Reply(status, body, retryAfter));
        }
    }
}
