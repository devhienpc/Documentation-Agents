package com.example.docsportal.drift;

import java.util.List;

/**
 * Kết quả phân loại Doc-Drift do {@link DriftClassifier} trả về.
 */
public record DriftResult(
        boolean valid,
        DriftStatus status,
        List<String> affectedDocIds,
        String reason,
        String promptVersion,
        String model,
        long latencyMs,
        int inputChars,
        Integer inputTokens,
        Integer outputTokens,
        boolean prefiltered,
        String error
) {
    public DriftResult {
        affectedDocIds = affectedDocIds != null ? List.copyOf(affectedDocIds) : List.of();
    }
}
