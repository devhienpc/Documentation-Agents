package com.example.docsportal.api;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

public class AlreadyAnalyzingException extends ResponseStatusException {

    private final long projectId;
    private final String jobId;
    private final Progress progress;

    public AlreadyAnalyzingException(long projectId, String jobId, Progress progress) {
        super(HttpStatus.CONFLICT);
        this.projectId = projectId;
        this.jobId = jobId;
        this.progress = progress;
    }

    public long projectId() {
        return projectId;
    }

    public String jobId() {
        return jobId;
    }

    public Progress progress() {
        return progress;
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Progress(String status, String stage, int progressPercent, String message, long elapsedSeconds,
                           @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt) {}
}
