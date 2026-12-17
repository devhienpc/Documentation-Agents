package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
        @JsonProperty("username") String username,
        @JsonProperty("email") String email,
        @JsonProperty("password") @NotBlank(message = "password không được để trống") String password
) {
    public String resolvedLogin() {
        if (username != null && !username.isBlank()) return username.trim();
        if (email != null && !email.isBlank()) return email.trim();
        return "";
    }
}