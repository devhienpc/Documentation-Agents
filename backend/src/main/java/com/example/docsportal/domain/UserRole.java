package com.example.docsportal.domain;

import java.util.Locale;

public enum UserRole {
    VIEWER,
    DEV,
    ADMIN;

    public static UserRole fromValue(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Role không được để trống");
        }
        return UserRole.valueOf(raw.trim().toUpperCase(Locale.ROOT));
    }
}