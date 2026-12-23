package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record LibraryProjectResponse(
        @JsonProperty("id") Long id,
        @JsonProperty("name") String name,
        @JsonProperty("display_name") String displayName,
        @JsonProperty("repo_url") String repoUrl,
        @JsonProperty("branch") String branch,
        @JsonProperty("latest_commit_sha") String latestCommitSha,
        @JsonProperty("status") String status,
        @JsonProperty("updated_at") Instant updatedAt
) {}