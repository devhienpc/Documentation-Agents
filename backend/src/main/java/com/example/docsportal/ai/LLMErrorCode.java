package com.example.docsportal.ai;

import org.springframework.http.HttpStatus;

/**
 * 4 mã lỗi chuẩn khi gọi mô hình AI (LLM).
 * Tuyệt đối không ánh xạ lỗi gọi mô hình sang HTTP 400 (lỗi tham số).
 */
public enum LLMErrorCode {

    LLM_UNAVAILABLE(
            HttpStatus.SERVICE_UNAVAILABLE,
            "Không kết nối được dịch vụ AI lúc này. Vui lòng thử lại sau."
    ),
    LLM_TIMEOUT(
            HttpStatus.GATEWAY_TIMEOUT,
            "Dịch vụ AI phản hồi quá thời gian chờ. Vui lòng thử lại."
    ),
    RATE_LIMITED(
            HttpStatus.TOO_MANY_REQUESTS,
            "Dịch vụ AI đang bị giới hạn tần suất hoặc quá tải. Vui lòng chờ một lát rồi thử lại."
    ),
    LLM_BAD_OUTPUT(
            HttpStatus.BAD_GATEWAY,
            "Dịch vụ AI trả về dữ liệu sai định dạng sau khi đã thử lại. Vui lòng thử lại."
    );

    private final HttpStatus httpStatus;
    private final String defaultMessage;

    LLMErrorCode(HttpStatus httpStatus, String defaultMessage) {
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
