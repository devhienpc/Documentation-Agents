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
        Instant updatedAt
) {}