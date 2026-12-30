package com.example.docsportal.api;

import com.example.docsportal.client.UpstreamFailure;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiError(String code, String message, String requestId, List<FieldError> fieldErrors, Long projectId) {

    public ApiError(String code, String message, String requestId, List<FieldError> fieldErrors) {
        this(code, message, requestId, fieldErrors, null);
    }

    private static final Logger log = LoggerFactory.getLogger(ApiError.class);
    private static final String INVALID_INPUT = "Dữ liệu nhập không hợp lệ. Kiểm tra các trường được báo lỗi.";

    public record FieldError(String field, String message) {}

    public static ApiError from(HttpServletRequest request, HttpStatusCode status, Throwable cause) {
        return from(request, status, cause, List.of());
    }

    static ApiError from(HttpServletRequest request, HttpStatusCode status, Throwable cause, List<FieldError> fields) {
        String requestId = RequestIdFilter.requestId(request);
        if (status.is5xxServerError() && cause != null) {
            log.error("HTTP {} {} requestId={}", request.getMethod(), status.value(), requestId, cause);
        } else {
            log.warn("HTTP {} {} requestId={}", request.getMethod(), status.value(), requestId);
        }

        if (cause instanceof UpstreamFailure failure) {
            return new ApiError(failure.code(), failure.publicMessage(), requestId, null);
        }
        if (cause instanceof AlreadyAnalyzingException duplicate) {
            return new ApiError("ALREADY_ANALYZING", "Dự án này đang được phân tích", requestId, null,
                    duplicate.projectId());
        }
        return switch (status.value()) {
            case 400 -> new ApiError("VALIDATION_ERROR", INVALID_INPUT, requestId, fields.isEmpty()
                    ? List.of(new FieldError("request", "Yêu cầu không hợp lệ")) : List.copyOf(fields));
            case 401 -> new ApiError("SESSION_EXPIRED", "Phiên đăng nhập đã hết hạn", requestId, null);
            case 403 -> new ApiError("FORBIDDEN", "Bạn không có quyền sử dụng chức năng này", requestId, null);
            case 404 -> new ApiError("NOT_FOUND", "Không tìm thấy nội dung yêu cầu", requestId, null);
            case 429 -> new ApiError("RATE_LIMITED", "Thử lại sau thời gian chờ được cung cấp", requestId, null);
            case 500 -> new ApiError("INTERNAL_ERROR", "Đã xảy ra lỗi. Mã tham chiếu: " + requestId, requestId, null);
            default -> fallback(status, requestId);
        };
    }

    private static ApiError fallback(HttpStatusCode status, String requestId) {
        HttpStatus knownStatus = HttpStatus.resolve(status.value());
        String code = knownStatus != null ? knownStatus.name() : "HTTP_" + status.value();
        String message = status.is5xxServerError()
                ? "Dịch vụ tạm thời không xử lý được yêu cầu. Mã tham chiếu: " + requestId
                : "Yêu cầu không thể thực hiện.";
        return new ApiError(code, message, requestId, null);
    }
}
