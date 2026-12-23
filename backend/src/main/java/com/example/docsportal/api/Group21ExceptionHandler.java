package com.example.docsportal.api;

import com.example.docsportal.client.Group21ConfigException;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.client.Group21RequestException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;
import java.util.concurrent.TimeoutException;

@RestControllerAdvice
public class Group21ExceptionHandler {

    @ExceptionHandler(Group21JobFailedException.class)
    public ResponseEntity<?> failedJob(Group21JobFailedException ex) {
        return ResponseEntity.status(502).body(Map.of(
                "error", "Group 2.1 analysis failed", "code", ex.errorCode(),
                "message", ex.errorMessage(), "job_id", ex.jobId()));
    }

    @ExceptionHandler(Group21ConfigException.class)
    public ResponseEntity<?> invalidConfiguration(Group21ConfigException ex) {
        return ResponseEntity.status(503).body(Map.of("code", "GROUP21_CONFIG", "message", ex.getMessage()));
    }

    @ExceptionHandler(Group21RequestException.class)
    public ResponseEntity<?> requestFailed(Group21RequestException ex) {
        return ResponseEntity.status(ex.status()).body(Map.of("code", "GROUP21_REQUEST", "message", ex.getMessage()));
    }

    @ExceptionHandler(TimeoutException.class)
    public ResponseEntity<?> timeout(TimeoutException ex) {
        return ResponseEntity.status(504).body(Map.of("code", "GROUP21_TIMEOUT", "message", "Group 2.1 analysis timed out"));
    }
}
