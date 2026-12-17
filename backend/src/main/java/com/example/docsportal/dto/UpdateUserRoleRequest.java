package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record UpdateUserRoleRequest(
        @JsonProperty("role")
        @NotBlank(message = "role không được để trống")
        String role
) {}