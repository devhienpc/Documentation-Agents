package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

// Phản hồi khởi tạo job từ POST /api/v1/docs/analyze.
@JsonIgnoreProperties(ignoreUnknown = true)
public record AnalyzeJobResponse(
        @JsonProperty("job_id") String jobId,
        @JsonProperty("status") String status
) {
}