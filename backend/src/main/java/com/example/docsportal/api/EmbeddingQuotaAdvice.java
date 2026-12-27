package com.example.docsportal.api;

import com.example.docsportal.search.EmbeddingQuotaException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@RestControllerAdvice
public class EmbeddingQuotaAdvice {
    @ExceptionHandler(EmbeddingQuotaException.class)
    public ResponseEntity<Map<String, String>> handleQuota(EmbeddingQuotaException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(ex.retryAfterSeconds()))
                .body(Map.of("error", ex.getMessage(), "message", ex.getMessage(),
                        "code", "EMBEDDING_QUOTA_EXCEEDED"));
    }
}
