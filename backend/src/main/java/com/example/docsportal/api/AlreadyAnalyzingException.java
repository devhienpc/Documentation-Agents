package com.example.docsportal.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class AlreadyAnalyzingException extends ResponseStatusException {

    private final long projectId;

    public AlreadyAnalyzingException(long projectId) {
        super(HttpStatus.CONFLICT);
        this.projectId = projectId;
    }

    public long projectId() {
        return projectId;
    }
}
