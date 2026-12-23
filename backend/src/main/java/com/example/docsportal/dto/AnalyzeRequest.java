package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record AnalyzeRequest(
        @JsonProperty("repo_url")
        String repoUrl,

        @JsonProperty("branch")
        String branch,

        @JsonProperty("commit_sha")
        String commitSha,

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("changed_files")
        List<String> changedFiles,

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("granularity")
        String granularity
) {
    public AnalyzeRequest {
        changedFiles = changedFiles == null ? null : List.copyOf(changedFiles);
    }

    public AnalyzeRequest(String repoUrl, String branch, String commitSha) {
        this(repoUrl, branch, commitSha, null, "node");
    }

    public AnalyzeRequest(String repoUrl, String branch, String commitSha, List<String> changedFiles) {
        this(repoUrl, branch, commitSha, changedFiles, "node");
    }

    public AnalyzeRequest withoutGranularity() {
        return new AnalyzeRequest(repoUrl, branch, commitSha, changedFiles, null);
    }
}