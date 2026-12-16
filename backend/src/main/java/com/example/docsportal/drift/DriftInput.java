package com.example.docsportal.drift;

import java.util.List;

/**
 * Đầu vào cho bộ phân loại Doc-Drift.
 */
public record DriftInput(
        String projectId,
        String fromCommit,
        String toCommit,
        List<FileDiff> diffs,
        List<ChangedNode> affectedNodes,
        List<DocContext> relatedDocs
) {
    public DriftInput {
        diffs = diffs != null ? List.copyOf(diffs) : List.of();
        affectedNodes = affectedNodes != null ? List.copyOf(affectedNodes) : List.of();
        relatedDocs = relatedDocs != null ? List.copyOf(relatedDocs) : List.of();
    }
}
