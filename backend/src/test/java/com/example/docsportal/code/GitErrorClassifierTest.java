package com.example.docsportal.code;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.junit.jupiter.api.Assertions.*;

class GitErrorClassifierTest {

    private static final String REPO = "https://github.com/owner/private-repo.git";
    private static final String SHA = "c37b80797cee775d7b9e490816d10a6cc34663b2";

    @Test
    void privateRepoAuthFailure_shouldMapToGithubUnavailable() {
        DriftDiffException ex = GitErrorClassifier.classify(
                "fatal: could not read Username for 'https://github.com': terminal prompts disabled",
                REPO,
                SHA,
                null
        );
        assertEquals(DriftDiffException.CODE_GITHUB_UNAVAILABLE, ex.getErrorCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getHttpStatus());
        assertTrue(ex.getMessage().contains("không công khai"));
    }

    @Test
    void rateLimit_shouldMapToGithubRateLimited() {
        DriftDiffException ex = GitErrorClassifier.classify(
                "fatal: unable to access 'https://github.com/owner/repo/': The requested URL returned error: 429 API rate limit exceeded",
                REPO,
                SHA,
                null
        );
        assertEquals(DriftDiffException.CODE_GITHUB_RATE_LIMITED, ex.getErrorCode());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getHttpStatus());
    }

    @Test
    void missingCommit_shouldMapToNotFound() {
        DriftDiffException ex = GitErrorClassifier.classify(
                "fatal: bad object c37b80797cee775d7b9e490816d10a6cc34663b2",
                REPO,
                SHA,
                null
        );
        assertEquals(DriftDiffException.CODE_NOT_FOUND, ex.getErrorCode());
        assertEquals(HttpStatus.NOT_FOUND, ex.getHttpStatus());
        assertTrue(ex.getMessage().contains("c37b807"));
    }

    @Test
    void missingRepository_shouldMapToNotFound() {
        DriftDiffException ex = GitErrorClassifier.classify(
                "remote: Repository not found.\nfatal: repository 'https://github.com/owner/missing/' not found",
                REPO,
                null,
                null
        );
        assertEquals(DriftDiffException.CODE_NOT_FOUND, ex.getErrorCode());
        assertEquals(HttpStatus.NOT_FOUND, ex.getHttpStatus());
    }

    @Test
    void timeout_shouldMapToGithubUnavailable() {
        DriftDiffException ex = GitErrorClassifier.classifyTimeout(REPO, SHA, null);
        assertEquals(DriftDiffException.CODE_GITHUB_UNAVAILABLE, ex.getErrorCode());
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getHttpStatus());
    }

    @Test
    void diffTruncated_shouldUseDiffTruncatedCode() {
        DriftDiffException ex = DriftDiffException.diffTruncated(5_000_000);
        assertEquals(DriftDiffException.CODE_DIFF_TRUNCATED, ex.getErrorCode());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getHttpStatus());
        assertTrue(ex.getMessage().contains("bị cắt"));
    }
}
