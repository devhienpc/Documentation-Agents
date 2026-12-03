package com.example.docsportal.dto;

import java.util.List;

public record FileSliceResponse(
        long projectId,
        String commitSha,
        String filePath,
        int totalLines,
        int startLine,
        int endLine,
        List<CodeLine> lines) {
    public record CodeLine(int lineNumber, String content) {
    }
}