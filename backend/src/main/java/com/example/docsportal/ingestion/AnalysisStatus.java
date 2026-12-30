package com.example.docsportal.ingestion;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

import java.time.Instant;
import java.util.List;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public record AnalysisStatus(
        long projectId,
        String jobId,
        String status,
        String stage,
        int progressPercent,
        String message,
        long elapsedSeconds,
        Instant updatedAt,
        String errorCode,
        String errorMessage,
        @JsonInclude(JsonInclude.Include.NON_NULL) Result result
) {
    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    public record Result(String commitSha, List<String> affectedDocIds, List<CodeMapNode> codeMap,
                         List<DocumentDto> documents) {}
}
