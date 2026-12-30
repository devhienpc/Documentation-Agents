package com.example.docsportal.client;

import com.example.docsportal.dto.AnalyzeRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class Group21ClientTest {

    private static final AnalyzeRequest REQUEST = new AnalyzeRequest("https://github.com/example/repo", "main", null);

    @ParameterizedTest
    @CsvSource({"429,RATE_LIMITED", "503,GROUP21_UNAVAILABLE"})
    void retriesOnBothEndpointsAndKeepsTheFinalRetryAfter(int status, String code) {
        AtomicInteger calls = new AtomicInteger();
        HttpStatus upstream = HttpStatus.valueOf(status);
        Group21Client client = fake(calls,
                response(upstream, "{}", "0"),
                response(HttpStatus.ACCEPTED, "{\"job_id\":\"job-1\"}", null),
                response(upstream, "{}", "0"),
                response(upstream, "{}", "0"),
                response(upstream, "{}", "0"),
                response(upstream, "{}", "0"));

        assertEquals("job-1", client.startAnalyze(REQUEST).jobId());
        UpstreamFailure failure = assertThrows(UpstreamFailure.class, () -> client.getJob("job-1"));
        assertEquals(code, failure.code());
        assertEquals(status, failure.status().value());
        assertEquals("0", failure.retryAfter());
        assertEquals(6, calls.get());
    }

    @Test
    void readsHttpDateWithoutSleepingBeyondThePollingBudget() {
        String date = ZonedDateTime.now(java.time.ZoneOffset.UTC).plusMinutes(2)
                .format(DateTimeFormatter.RFC_1123_DATE_TIME);
        AtomicInteger calls = new AtomicInteger();
        Group21Client client = fake(calls, response(HttpStatus.SERVICE_UNAVAILABLE, "{}", date));

        UpstreamFailure failure = assertThrows(UpstreamFailure.class, () -> client.pollUntilDone("job-1"));
        assertEquals("GROUP21_UNAVAILABLE", failure.code());
        assertEquals(date, failure.retryAfter());
        assertEquals(1, calls.get());
    }

    @Test
    void mapsReadTimeoutToGatewayTimeout() {
        Group21Client client = new Group21Client(
                RestClient.builder().requestInterceptor((request, body, execution) -> {
                    throw new SocketTimeoutException("Simulated read timeout");
                }), "http://mock-21.invalid", "test-key", 5, 5_000);

        UpstreamFailure failure = assertThrows(UpstreamFailure.class, () -> client.getJob("job-1"));
        assertEquals("GROUP21_TIMEOUT", failure.code());
        assertEquals(HttpStatus.GATEWAY_TIMEOUT, failure.status());
    }

    @ParameterizedTest
    @CsvSource({
            "Không thể phân tích nhánh này.,Không thể phân tích nhánh này.",
            "Token abc123,Phân tích thất bại",
            "Failed at C:/workspace/private,Phân tích thất bại"
    })
    void exposesOnlySafeFailedJobMessages(String upstreamMessage, String expected) {
        String failedJob = """
                {"job_id":"job-1","status":"failed","error":{"code":"FAILED","message":"%s"}}
                """.formatted(upstreamMessage);
        Group21Client client = fake(new AtomicInteger(), response(HttpStatus.OK, failedJob, null));

        Group21JobFailedException failure = assertThrows(
                Group21JobFailedException.class, () -> client.pollUntilDone("job-1"));
        assertEquals("GROUP21_JOB_FAILED", failure.code());
        assertEquals(HttpStatus.BAD_GATEWAY, failure.status());
        assertEquals(expected, failure.publicMessage());
    }

    private static Group21Client fake(AtomicInteger calls, MockClientHttpResponse... responses) {
        var queue = new ArrayDeque<>(List.of(responses));
        RestClient.Builder builder = RestClient.builder().requestInterceptor((request, body, execution) -> {
            calls.incrementAndGet();
            return queue.remove();
        });
        return new Group21Client(builder, "http://mock-21.invalid", "test-key", 5, 5_000);
    }

    private static MockClientHttpResponse response(HttpStatus status, String body, String retryAfter) {
        var response = new MockClientHttpResponse(body.getBytes(StandardCharsets.UTF_8), status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        if (retryAfter != null) {
            response.getHeaders().set(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        return response;
    }
}
