package com.example.docsportal.drift;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * Nhãn phân loại mức độ lệch tài liệu (Doc-Drift).
 */
public enum DriftStatus {
    NO_CHANGE("no_change"),
    MINOR("minor"),
    MAJOR_DRIFT("major_drift");

    private final String jsonValue;

    DriftStatus(String jsonValue) {
        this.jsonValue = jsonValue;
    }

    @JsonValue
    public String jsonValue() {
        return jsonValue;
    }

    public static DriftStatus fromJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (DriftStatus status : values()) {
            if (status.jsonValue.equals(normalized)) {
                return status;
            }
        }
        return null;
    }
}
