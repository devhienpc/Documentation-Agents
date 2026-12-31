package com.example.docsportal.client;

import org.springframework.http.HttpStatus;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.concurrent.TimeoutException;

public class UpstreamFailure extends RuntimeException {

    public enum Kind {
        RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Thử lại sau thời gian chờ được cung cấp"),
        GROUP21_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Dịch vụ phân tích tạm thời không khả dụng"),
        GROUP21_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Dịch vụ phân tích phản hồi quá lâu. Vui lòng thử lại."),
        GROUP21_JOB_FAILED(HttpStatus.BAD_GATEWAY, "Phân tích thất bại");

        private final HttpStatus status;
        private final String message;

        Kind(HttpStatus status, String message) {
            this.status = status;
            this.message = message;
        }
    }

    private final Kind kind;
    private final String retryAfter;

    public UpstreamFailure(Kind kind, String diagnostic, Throwable cause) {
        this(kind, diagnostic, cause, null);
    }

    protected UpstreamFailure(Kind kind, String diagnostic, Throwable cause, String retryAfter) {
        super(diagnostic, cause);
        this.kind = kind;
        this.retryAfter = retryAfter;
    }

    public String code() { return kind.name(); }

    public HttpStatus status() { return kind.status; }

    public String publicMessage() { return kind.message; }

    public String retryAfter() { return retryAfter; }

    public Long retryAfterSeconds(Instant now) {
        RetryAfter parsed = RetryAfter.parse(retryAfter, now);
        if (parsed == null) {
            return null;
        }
        return parsed.delay().getSeconds() + (parsed.delay().getNano() == 0 ? 0 : 1);
    }

    public static boolean isTimeout(Throwable cause) {
        for (Throwable current = cause; current != null; current = current.getCause()) {
            if (current instanceof SocketTimeoutException || current instanceof HttpTimeoutException
                    || current instanceof TimeoutException) {
                return true;
            }
        }
        return false;
    }
}
