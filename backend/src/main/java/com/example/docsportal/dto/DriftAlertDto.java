package com.example.docsportal.dto;

import java.time.Instant;

public record DriftAlertDto(
        Long id,
        Long projectId,
        String alertCode,
        String severity,
        String status,
        String docId,
        String docPath,
        String nodeId,
        String filePath,
        String baseCommitSha,
        String headCommitSha,
        String title,
        String reason,
        Instant createdAt,
        Instant updatedAt,
        String updateJobId,
        String updateErrorCode,
        String updateErrorMessage
) {
    public DriftAlertDto(
            Long id,
            Long projectId,
            String alertCode,
            String severity,
            String status,
            String docId,
            String docPath,
            String nodeId,
            String filePath,
            String baseCommitSha,
            String headCommitSha,
            String title,
            String reason,
            Instant createdAt,
            Instant updatedAt
    ) {
        this(
                id,
                projectId,
                alertCode,
                severity,
                status,
                docId,
                docPath,
                nodeId,
                filePath,
                baseCommitSha,
                headCommitSha,
                title,
                reason,
                createdAt,
                updatedAt,
                null,
                null,
                null
        );
    }
}
