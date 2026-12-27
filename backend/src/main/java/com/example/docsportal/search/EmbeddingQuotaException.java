package com.example.docsportal.search;

import java.time.Duration;

public class EmbeddingQuotaException extends RuntimeException {
    private final Duration retryDelay;

    public EmbeddingQuotaException(Duration retryDelay) {
        super("Dịch vụ Gemini đã chạm giới hạn sử dụng embedding. Vui lòng thử lại sau "
                + retryDelay.plusNanos(999_999_999).toSeconds() + " giây.");
        this.retryDelay = retryDelay;
    }

    public Duration retryDelay() {
        return retryDelay;
    }

    public long retryAfterSeconds() {
        return retryDelay.plusNanos(999_999_999).toSeconds();
    }
}
