package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record DriftClassificationResult(

        @JsonProperty("drift_status")
        String driftStatus,

        @JsonProperty("affected_doc_ids")
        List<String> affectedDocIds,

        @JsonProperty("reason")
        String reason

) {}