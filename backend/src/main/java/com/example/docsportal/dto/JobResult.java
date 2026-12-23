package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

// DTO đại diện cho kết quả trả về từ API GET /api/v1/docs/jobs/{id} của Nhóm 2.1.
@JsonIgnoreProperties(ignoreUnknown = true)
public record JobResult(
        @JsonProperty("job_id") String jobId,
        @JsonProperty("status") String status,
        @JsonProperty("commit_sha") String commitSha,
        @JsonProperty("progress") Integer progress,
        @JsonProperty("deduplicated") Boolean deduplicated,
        @JsonProperty("error") JobError error,
        @JsonProperty("code_map") List<CodeMapNode> codeMap,
        @JsonProperty("documents") List<DocumentDto> documents,
        @JsonIgnore String rawJson
) {
    public JobResult {
        codeMap = codeMap == null ? List.of() : List.copyOf(codeMap);
        documents = documents == null ? List.of() : List.copyOf(documents);
    }

    public JobResult(String jobId, String status, String commitSha, Integer progress,
                     Boolean deduplicated, JobError error, List<CodeMapNode> codeMap,
                     List<DocumentDto> documents) {
        this(jobId, status, commitSha, progress, deduplicated, error, codeMap, documents, null);
    }

    public JobResult withRawJson(String json) {
        return new JobResult(jobId, status, commitSha, progress, deduplicated, error, codeMap, documents, json);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record JobError(
            @JsonProperty("code") String code,
            @JsonProperty("message") String message
    ) {
    }
}
