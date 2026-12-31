package com.example.docsportal.api;

import com.example.docsportal.client.UpstreamFailure;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ApiError(String timestamp, int status, String code, String message,
                       @JsonProperty("request_id") String requestId, String path,
                       Map<String, Object> details) {

    private static final Logger log = LoggerFactory.getLogger(ApiError.class);
    private static final String INVALID_INPUT = "Dữ liệu nhập không hợp lệ. Kiểm tra các trường được báo lỗi.";

    public record FieldError(String field, String message) {}

    public static ApiError from(HttpServletRequest request, HttpStatusCode status, Throwable cause) {
        return from(request, status, cause, List.of());
    }

    static ApiError from(HttpServletRequest request, HttpStatusCode status, Throwable cause, List<FieldError> fields) {
        String requestId = RequestIdFilter.requestId(request);
        String path = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String originalPath
                ? originalPath : request.getRequestURI();
        Instant now = Instant.now();
        if (status.is5xxServerError() && cause != null) {
            log.error("HTTP {} {} {} requestId={}", request.getMethod(), path, status.value(), requestId, cause);
        } else {
            log.warn("HTTP {} {} {} requestId={}", request.getMethod(), path, status.value(), requestId);
        }

        String code;
        String message;
        Map<String, Object> details = Map.of();
        if (cause instanceof UpstreamFailure failure) {
            code = failure.code();
            message = failure.publicMessage();
            Long seconds = failure.retryAfterSeconds(now);
            if (seconds != null) {
                details = Map.of("retry_after_seconds", seconds);
            }
        } else if (cause instanceof AlreadyAnalyzingException duplicate) {
            code = "ALREADY_ANALYZING";
            message = "Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.";
            details = Map.of("project_id", duplicate.projectId(), "job_id", duplicate.jobId(),
                    "progress", duplicate.progress());
        } else {
            code = switch (status.value()) {
                case 400 -> "VALIDATION_ERROR";
                case 401 -> "SESSION_EXPIRED";
                case 403 -> "FORBIDDEN";
                case 404 -> "NOT_FOUND";
                case 429 -> "RATE_LIMITED";
                case 500 -> "INTERNAL_ERROR";
                default -> {
                    HttpStatus known = HttpStatus.resolve(status.value());
                    yield known != null ? known.name() : "HTTP_" + status.value();
                }
            };
            message = switch (status.value()) {
                case 400 -> INVALID_INPUT;
                case 401 -> "Phiên đăng nhập đã hết hạn";
                case 403 -> "Bạn không có quyền sử dụng chức năng này";
                case 404 -> "Không tìm thấy nội dung yêu cầu";
                case 429 -> "Thử lại sau thời gian chờ được cung cấp";
                case 500 -> "Đã xảy ra lỗi. Mã tham chiếu: " + requestId;
                default -> status.is5xxServerError()
                        ? "Dịch vụ tạm thời không xử lý được yêu cầu. Mã tham chiếu: " + requestId
                        : "Yêu cầu không thể thực hiện.";
            };
            if (status.value() == 400) {
                details = Map.of("field_errors", fields.isEmpty()
                        ? List.of(new FieldError("request", "Yêu cầu không hợp lệ")) : List.copyOf(fields));
            }
            if ((status.value() == 409 || status.value() == 422)
                    && cause instanceof ResponseStatusException explicit
                    && explicit.getCause() == null && explicit.getReason() != null) {
                message = explicit.getReason();
            }
        }
        return new ApiError(now.toString(), status.value(), code, message, requestId, path, details);
    }
}
