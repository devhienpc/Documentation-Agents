package com.example.docsportal.dto;

import com.example.docsportal.domain.UserRole;

import java.time.Instant;

public record UserRecord(
        Long id,
        String username,
        String email,
        String passwordHash,
        UserRole role,
        boolean enabled,
        Instant createdAt
) {}