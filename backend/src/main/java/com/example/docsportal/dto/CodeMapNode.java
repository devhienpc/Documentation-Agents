package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

// DTO biểu diễn một node trong bản đồ mã nguồn (code_map) do Nhóm 2.1 trích xuất.
@JsonIgnoreProperties(ignoreUnknown = true)
public record CodeMapNode(
        @JsonProperty("node_id") String nodeId,
        @JsonProperty("name") String name,
        @JsonProperty("file_path") String filePath,
        @JsonProperty("start_line") Integer startLine,
        @JsonProperty("end_line") Integer endLine,
        @JsonProperty("calls") List<String> calls
) {
    public CodeMapNode {
        calls = calls == null ? List.of() : calls;
    }
}