package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

public record UpdateUserStatusRequest(
        @JsonProperty("enabled")
        @NotNull(message = "enabled không được để trống")
        Boolean enabled
) {}