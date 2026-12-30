package com.example.docsportal.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeminiLLMClientTest {

    private static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    private static final String MODEL = "gemini-test-model";
    private static final String ENDPOINT = BASE_URL + "/models/" + MODEL + ":generateContent";
    private static final String VALID_GEMINI_JSON = """
            {
              "candidates": [
                { "content": { "parts": [ { "text": "{\\"answer\\":\\"OK\\",\\"citations\\":[],\\"found\\":true}" } ] } }
              ],
              "usageMetadata": { "promptTokenCount": 5, "candidatesTokenCount": 3, "totalTokenCount": 8 }
            }
            """;

    private record Harness(GeminiLLMClient client, MockRestServiceServer server, AtomicInteger sleeps) {}

    private Harness createHarness(int timeoutSeconds, int maxRetries) {
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE_URL);
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        AtomicInteger sleeps = new AtomicInteger(0);
        GeminiLLMClient client = new GeminiLLMClient(
                new ObjectMapper(),
                builder.build(),
                "test-fake-key",
                MODEL,
                timeoutSeconds,
                maxRetries,
                ms -> sleeps.incrementAndGet()
        );
        return new Harness(client, server, sleeps);
    }

    @Test
    void networkFailureMapsToLlmUnavailable503WithoutRetry() {
        Harness h = createHarness(10, 2);
        h.server().expect(times(1), requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andRespond(req -> {
                    throw new ResourceAccessException("I/O error", new UnknownHostException("generativelanguage.googleapis.com"));
                });

        LLMException ex = assertThrows(LLMException.class, () -> h.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.LLM_UNAVAILABLE, ex.getErrorCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getHttpStatus());
        assertEquals(0, h.sleeps().get());
        h.server().verify();
    }

    @Test
    void connectExceptionMapsToLlmUnavailable503() {
        Harness h = createHarness(10, 2);
        h.server().expect(times(1), requestTo(ENDPOINT))
                .andRespond(req -> {
                    throw new ResourceAccessException("Connection refused", new ConnectException("Connection refused"));
                });

        LLMException ex = assertThrows(LLMException.class, () -> h.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.LLM_UNAVAILABLE, ex.getErrorCode());
        assertEquals(503, ex.getHttpStatus().value());
        h.server().verify();
    }

    @Test
    void timeoutRetriesUpToMaxRetriesThenThrowsLlmTimeout504() {
        Harness h = createHarness(15, 2);
        h.server().expect(times(3), requestTo(ENDPOINT))
                .andRespond(req -> {
                    throw new ResourceAccessException("Read timed out", new SocketTimeoutException("Read timed out"));
                });

        LLMException ex = assertThrows(LLMException.class, () -> h.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.LLM_TIMEOUT, ex.getErrorCode());
        assertEquals(HttpStatus.GATEWAY_TIMEOUT, ex.getHttpStatus());
        assertEquals(2, h.sleeps().get());
        h.server().verify();
    }

    @Test
    void rateLimit429RetriesThenThrowsRateLimited429WithRetryAfter() {
        Harness h = createHarness(15, 2);
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.RETRY_AFTER, "12");
        h.server().expect(times(3), requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).headers(headers).body("rate limited"));

        LLMException ex = assertThrows(LLMException.class, () -> h.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.RATE_LIMITED, ex.getErrorCode());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getHttpStatus());
        assertEquals(12, ex.getRetryAfterSeconds());
        assertEquals(2, h.sleeps().get());
        h.server().verify();
    }

    @Test
    void transient503RetriesAndSucceedsOnSecondAttempt() {
        Harness h = createHarness(15, 2);
        h.server().expect(times(1), requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).body("overloaded"));
        h.server().expect(times(1), requestTo(ENDPOINT))
                .andRespond(withSuccess(VALID_GEMINI_JSON, MediaType.APPLICATION_JSON));

        LLMClient.ChatResult result = h.client().chatWithUsage("sys", "user");
        assertTrue(result.text().contains("\"found\":true"));
        assertEquals(8, result.usageMetadata().totalTokens());
        assertEquals(1, h.sleeps().get());
        h.server().verify();
    }

    @Test
    void clientError400And401NeverRetryAndNeverReturn400() {
        Harness h400 = createHarness(15, 2);
        h400.server().expect(times(1), requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("bad request"));

        LLMException ex400 = assertThrows(LLMException.class, () -> h400.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.LLM_UNAVAILABLE, ex400.getErrorCode());
        assertEquals(503, ex400.getHttpStatus().value());
        assertEquals(0, h400.sleeps().get());
        h400.server().verify();

        Harness h401 = createHarness(15, 2);
        h401.server().expect(times(1), requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("invalid key"));

        LLMException ex401 = assertThrows(LLMException.class, () -> h401.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.LLM_UNAVAILABLE, ex401.getErrorCode());
        assertEquals(503, ex401.getHttpStatus().value());
        assertEquals(0, h401.sleeps().get());
        h401.server().verify();
    }

    @Test
    void invalidJsonResponseThrowsLlmBadOutput502() {
        Harness h = createHarness(15, 2);
        h.server().expect(times(1), requestTo(ENDPOINT))
                .andRespond(withSuccess("not-json-at-all", MediaType.APPLICATION_JSON));

        LLMException ex = assertThrows(LLMException.class, () -> h.client().chat("sys", "user"));
        assertEquals(LLMErrorCode.LLM_BAD_OUTPUT, ex.getErrorCode());
        assertEquals(HttpStatus.BAD_GATEWAY, ex.getHttpStatus());
        h.server().verify();
    }

    @Test
    void maxRetriesIsHardCappedAndTimeoutDefaultsSafely() {
        Harness h = createHarness(0, 999);
        assertEquals(GeminiLLMClient.DEFAULT_TIMEOUT_SECONDS, h.client().getTimeoutSeconds());
        assertEquals(GeminiLLMClient.HARD_MAX_RETRIES, h.client().getMaxRetries());
    }
}
