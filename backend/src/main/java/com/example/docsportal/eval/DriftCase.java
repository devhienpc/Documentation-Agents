package com.example.docsportal.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Một ca kiểm thử đã gắn nhãn cho bài toán Doc-Drift trong {@code eval/drift_cases.json}.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DriftCase(
        @JsonProperty("case_id") String caseId,
        @JsonProperty("base_sha") String baseSha,
        @JsonProperty("case_sha") String caseSha,
        @JsonProperty("fork_repo") String forkRepo,
        @JsonProperty("changed_files") List<String> changedFiles,
        @JsonProperty("description") String description,
        @JsonProperty("label") String label,
        @JsonProperty("expected_affected_doc_ids") List<String> expectedAffectedDocIds,
        @JsonProperty("reason") String reason,
        @JsonProperty("labeled_by") String labeledBy,
        @JsonProperty("ambiguous") boolean ambiguous,
        @JsonProperty("sample") boolean sample
) {
    public DriftCase {
        changedFiles = changedFiles != null ? List.copyOf(changedFiles) : List.of();
        expectedAffectedDocIds = expectedAffectedDocIds != null ? List.copyOf(expectedAffectedDocIds) : List.of();
    }
}
