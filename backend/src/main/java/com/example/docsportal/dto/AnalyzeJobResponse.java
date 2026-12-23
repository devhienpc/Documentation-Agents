package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AnalyzeJobResponse(
        @JsonProperty("job_id") String jobId,
        @JsonProperty("status") String status,
        @JsonProperty("deduplicated") Boolean deduplicated
) {
    public boolean isDeduplicated() {
        return Boolean.TRUE.equals(deduplicated);
    }
}