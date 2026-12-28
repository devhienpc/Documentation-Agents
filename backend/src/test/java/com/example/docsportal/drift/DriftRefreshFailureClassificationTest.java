package com.example.docsportal.drift;

import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.code.DriftDiffException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DriftRefreshFailureClassificationTest {

    @Test
    void shouldPreserveDriftDiffExceptionCodeAndMessage() {
        DriftDiffException ex = DriftDiffException.notFound("Commit không tồn tại", null);
        var info = DriftRefreshService.classifyUpdateFailure(ex);
        assertEquals(DriftDiffException.CODE_NOT_FOUND, info.errorCode());
        assertEquals("Commit không tồn tại", info.errorMessage());
    }

    @Test
    void shouldNormalizeGroup21RateLimitError() {
        Group21JobFailedException ex = new Group21JobFailedException("job-1", "RATE_LIMIT", "GitHub rate limit");
        var info = DriftRefreshService.classifyUpdateFailure(ex);
        assertEquals(DriftDiffException.CODE_GITHUB_RATE_LIMITED, info.errorCode());
        assertEquals("GitHub rate limit", info.errorMessage());
    }

    @Test
    void shouldMapHttp404ToNotFound() {
        var ex = HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null);
        var info = DriftRefreshService.classifyUpdateFailure(ex);
        assertEquals(DriftDiffException.CODE_NOT_FOUND, info.errorCode());
    }

    @Test
    void shouldMapTimeoutException() {
        var info = DriftRefreshService.classifyUpdateFailure(new TimeoutException("boom"));
        assertEquals("UPDATE_TIMEOUT", info.errorCode());
        assertTrue(info.errorMessage().contains("giữ nguyên"));
    }
}
