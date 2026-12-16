package com.example.docsportal.dto;

import com.example.docsportal.domain.UserRole;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record UserResponse(
        @JsonProperty("id") Long id,
        @JsonProperty("username") String username,
        @JsonProperty("email") String email,
        @JsonProperty("role") UserRole role,
        @JsonProperty("enabled") boolean enabled,
        @JsonProperty("created_at") Instant createdAt
) {
    public static UserResponse fromRecord(UserRecord user) {
        return new UserResponse(
                user.id(),
                user.username(),
                user.email() != null ? user.email() : "",
                user.role(),
                user.enabled(),
                user.createdAt()
        );
    }
}