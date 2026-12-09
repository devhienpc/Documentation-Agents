package com.example.docsportal.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

public record DocDetailResponse(
        long id,
        long projectId,
        String docId,
        String title,
        String path,
        String markdown,
        String mermaidDiagram,
        JsonNode sourceNodeIds,
        List<SpecItem> specs
) {
    public record SpecItem(
            long id,
            String key,
            String value
    ) {}
}
