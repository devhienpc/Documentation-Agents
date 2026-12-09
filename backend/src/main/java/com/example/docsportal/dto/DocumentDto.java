package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

// DTO biểu diễn một tài liệu kỹ thuật do Nhóm 2.1 sinh ra.
@JsonIgnoreProperties(ignoreUnknown = true)
public record DocumentDto(
        @JsonProperty("doc_id") String docId,
        @JsonProperty("title") String title,
        @JsonProperty("path") String path,
        @JsonProperty("markdown") String markdown,
        @JsonProperty("mermaid_diagram") String mermaidDiagram,
        @JsonProperty("source_node_ids") List<String> sourceNodeIds,
        @JsonProperty("specs") List<SpecItem> specs
) {
    public DocumentDto {
        sourceNodeIds = sourceNodeIds == null ? List.of() : sourceNodeIds;
        specs = specs == null ? List.of() : specs;
    }
}
