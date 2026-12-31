package com.example.docsportal.client;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

record RetryAfter(String header, Duration delay) {
    static RetryAfter parse(String value, Instant now) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String header = value.trim();
        if (header.matches("[0-9]+")) {
            try {
                return new RetryAfter(header, Duration.ofSeconds(Long.parseLong(header)));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        try {
            Instant retryAt = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = retryAt.isAfter(now) ? Duration.between(now, retryAt) : Duration.ZERO;
            return new RetryAfter(header, delay);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }
}
