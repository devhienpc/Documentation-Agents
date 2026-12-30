package com.example.docsportal.ai;

import org.springframework.http.HttpStatus;

/**
 * Ngoại lệ miền riêng cho mọi lỗi phát sinh khi gọi mô hình AI (LLM).
 */
public class LLMException extends RuntimeException {

    private final LLMErrorCode errorCode;
    private final HttpStatus httpStatus;
    private final Integer retryAfterSeconds;

    public LLMException(LLMErrorCode errorCode, String message, Integer retryAfterSeconds, Throwable cause) {
        super(message == null || message.isBlank() ? errorCode.getDefaultMessage() : message, cause);
        this.errorCode = errorCode;
        this.httpStatus = errorCode.getHttpStatus();
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public LLMException(LLMErrorCode errorCode, String message, Throwable cause) {
        this(errorCode, message, null, cause);
    }

    public LLMException(LLMErrorCode errorCode, String message) {
        this(errorCode, message, null, null);
    }

    public LLMErrorCode getErrorCode() {
        return errorCode;
    }

    public String getErrorCodeName() {
        return errorCode.name();
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public Integer getRetryAfterSeconds() {
        return retryAfterSeconds;
    }

    public static LLMException unavailable(String message, Throwable cause) {
        return new LLMException(LLMErrorCode.LLM_UNAVAILABLE, message, cause);
    }

    public static LLMException timeout(String message, Throwable cause) {
        return new LLMException(LLMErrorCode.LLM_TIMEOUT, message, cause);
    }

    public static LLMException rateLimited(Integer retryAfterSeconds, Throwable cause) {
        String msg = retryAfterSeconds != null && retryAfterSeconds > 0
                ? "Dịch vụ AI đang bị giới hạn tần suất. Vui lòng thử lại sau khoảng " + retryAfterSeconds + " giây."
                : LLMErrorCode.RATE_LIMITED.getDefaultMessage();
        return new LLMException(LLMErrorCode.RATE_LIMITED, msg, retryAfterSeconds, cause);
    }

    public static LLMException badOutput(String message, Throwable cause) {
        return new LLMException(LLMErrorCode.LLM_BAD_OUTPUT, message, cause);
    }
}
