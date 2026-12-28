package com.example.docsportal.code;

import org.springframework.http.HttpStatus;

/**
 * Ngoại lệ có mã lỗi rõ ràng cho các thao tác lấy diff / đồng bộ mã nguồn từ GitHub.
 */
public class DriftDiffException extends RuntimeException {

    public static final String CODE_GITHUB_UNAVAILABLE = "GITHUB_UNAVAILABLE";
    public static final String CODE_NOT_FOUND = "NOT_FOUND";
    public static final String CODE_GITHUB_RATE_LIMITED = "GITHUB_RATE_LIMITED";
    public static final String CODE_DIFF_TRUNCATED = "DIFF_TRUNCATED";

    private final String errorCode;
    private final HttpStatus httpStatus;

    public DriftDiffException(String errorCode, String message, HttpStatus httpStatus) {
        this(errorCode, message, httpStatus, null);
    }

    public DriftDiffException(String errorCode, String message, HttpStatus httpStatus, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus != null ? httpStatus : HttpStatus.BAD_GATEWAY;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public static DriftDiffException githubUnavailable(String message, Throwable cause) {
        return new DriftDiffException(CODE_GITHUB_UNAVAILABLE, message, HttpStatus.SERVICE_UNAVAILABLE, cause);
    }

    public static DriftDiffException notFound(String message, Throwable cause) {
        return new DriftDiffException(CODE_NOT_FOUND, message, HttpStatus.NOT_FOUND, cause);
    }

    public static DriftDiffException rateLimited(String message, Throwable cause) {
        return new DriftDiffException(CODE_GITHUB_RATE_LIMITED, message, HttpStatus.TOO_MANY_REQUESTS, cause);
    }

    public static DriftDiffException diffTruncated(long maxChars) {
        return new DriftDiffException(
                CODE_DIFF_TRUNCATED,
                "Diff quá lớn và đã bị cắt (vượt quá giới hạn " + maxChars + " ký tự). Vui lòng thu hẹp phạm vi commit hoặc phân tích lại toàn bộ dự án.",
                HttpStatus.UNPROCESSABLE_ENTITY
        );
    }
}
