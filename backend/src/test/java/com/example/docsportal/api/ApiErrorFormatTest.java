package com.example.docsportal.api;

import com.example.docsportal.client.UpstreamFailure;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ApiErrorFormatTest {

    private final org.springframework.test.web.servlet.MockMvc mvc =
            MockMvcBuilders.standaloneSetup(new FailingController(), new ApiErrorController())
                    .setControllerAdvice(new ApiExceptionHandler())
                    .addFilters(new RequestIdFilter())
                    .build();

    @ParameterizedTest
    @CsvSource({
            "RATE_LIMITED,429,30,30",
            "GROUP21_UNAVAILABLE,503,'Wed, 21 Oct 2015 07:28:00 GMT',0"
    })
    void upstreamErrorPreservesHeaderAndReportsSeconds(String code, int statusCode, String retryAfter, int seconds)
            throws Exception {
        mvc.perform(get("/test/upstream/{code}", code).header(HttpHeaders.RETRY_AFTER, retryAfter))
                .andExpect(status().is(statusCode))
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, retryAfter))
                .andExpect(jsonPath("$.status").value(statusCode))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.details.retry_after_seconds").value(seconds));
    }

    @Test
    void servletErrorUsesOriginalPathAndSafeBody() throws Exception {
        mvc.perform(get("/error")
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/api/test")
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 500)
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("internal detail")))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.path").value("/api/test"))
                .andExpect(jsonPath("$.details").isEmpty())
                .andExpect(jsonPath("$.trace").doesNotExist())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("internal detail"))))
                .andExpect(result -> {
                    var json = new com.fasterxml.jackson.databind.ObjectMapper()
                            .readTree(result.getResponse().getContentAsByteArray());
                    assertDoesNotThrow(() -> Instant.parse(json.get("timestamp").asText()));
                    assertEquals(result.getResponse().getHeader(RequestIdFilter.HEADER),
                            json.get("request_id").asText());
                });
    }

    @RestController
    static class FailingController {
        @GetMapping("/test/upstream/{code}")
        void fail(@PathVariable("code") UpstreamFailure.Kind kind,
                  @RequestHeader(HttpHeaders.RETRY_AFTER) String retryAfter) {
            throw new TestUpstreamFailure(kind, retryAfter);
        }
    }

    private static class TestUpstreamFailure extends UpstreamFailure {
        TestUpstreamFailure(Kind kind, String retryAfter) {
            super(kind, "simulated upstream error", null, retryAfter);
        }
    }
}
