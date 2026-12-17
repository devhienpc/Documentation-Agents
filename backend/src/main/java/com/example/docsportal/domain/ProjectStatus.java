package com.example.docsportal.domain;

import java.util.Locale;

public enum ProjectStatus {
    ANALYZING("analyzing"),
    READY("ready"),
    FAILED("failed");

    private final String value;

    ProjectStatus(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static ProjectStatus fromDb(String raw) {
        if (raw == null || raw.isBlank()) {
            return ANALYZING;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "analyzing", "pending", "processing" -> ANALYZING;
            case "ready" -> READY;
            case "failed", "error" -> FAILED;
            default -> throw new IllegalArgumentException("Trạng thái project không hợp lệ: " + raw);
        };
    }
}