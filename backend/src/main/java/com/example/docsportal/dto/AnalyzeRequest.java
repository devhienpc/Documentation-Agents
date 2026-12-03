package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

// Payload gửi sang endpoint kích hoạt phân tích của Nhóm 2.1.
public record AnalyzeRequest(
        @JsonProperty("repo_url") String repoUrl,
        @JsonProperty("branch") String branch,
        @JsonProperty("commit_sha") String commitSha
) {
}