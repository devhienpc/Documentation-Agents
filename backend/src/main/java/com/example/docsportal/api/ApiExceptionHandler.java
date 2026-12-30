package com.example.docsportal.api;

import com.example.docsportal.client.UpstreamFailure;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.List;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(UpstreamFailure.class)
    protected ResponseEntity<Object> upstreamFailure(UpstreamFailure ex, WebRequest request) {
        HttpHeaders headers = new HttpHeaders();
        if (ex.retryAfter() != null) {
            headers.set(HttpHeaders.RETRY_AFTER, ex.retryAfter());
        }
        return handleExceptionInternal(ex, null, headers, ex.status(), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    protected ResponseEntity<Object> forbidden(AccessDeniedException ex, WebRequest request) {
        return handleExceptionInternal(ex, null, HttpHeaders.EMPTY, HttpStatus.FORBIDDEN, request);
    }

    @ExceptionHandler(AuthenticationException.class)
    protected ResponseEntity<Object> unauthenticated(AuthenticationException ex, WebRequest request) {
        return handleExceptionInternal(ex, null, HttpHeaders.EMPTY, HttpStatus.UNAUTHORIZED, request);
    }

    @ExceptionHandler(Exception.class)
    protected ResponseEntity<Object> unexpected(Exception ex, WebRequest request) {
        return handleExceptionInternal(ex, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request
    ) {
        ServletWebRequest webRequest = (ServletWebRequest) request;
        if (webRequest.getResponse() != null && webRequest.getResponse().isCommitted()) {
            return super.handleExceptionInternal(ex, body, headers, status, request);
        }
        HttpServletRequest servletRequest = webRequest.getRequest();
        List<ApiError.FieldError> fields = status.value() == 400 ? validationFields(ex) : List.of();
        ApiError error = ApiError.from(servletRequest, status, ex, fields);
        if ((status.value() == 409 || status.value() == 422)
                && ex instanceof ResponseStatusException explicit
                && explicit.getCause() == null && explicit.getReason() != null) {
            error = new ApiError(error.code(), explicit.getReason(), error.requestId(), null);
        }
        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_JSON);
        return super.handleExceptionInternal(ex, error, responseHeaders, status, request);
    }

    private List<ApiError.FieldError> validationFields(Exception ex) {
        return switch (ex) {
            case InvalidFieldException invalid -> List.of(invalid.fieldError());
            case MethodArgumentNotValidException invalid -> invalid.getBindingResult().getAllErrors().stream()
                    .map(error -> new ApiError.FieldError(
                            error instanceof org.springframework.validation.FieldError field ? field.getField() : "body",
                            error.getDefaultMessage() == null ? "Giá trị không hợp lệ" : error.getDefaultMessage()
                    ))
                    .toList();
            case HandlerMethodValidationException invalid -> invalid.getParameterValidationResults().stream()
                    .map(result -> new ApiError.FieldError(result.getMethodParameter().getParameterName() == null
                            ? "request" : result.getMethodParameter().getParameterName(), "Giá trị không hợp lệ"))
                    .toList();
            case MissingServletRequestParameterException missing ->
                    List.of(new ApiError.FieldError(missing.getParameterName(), "Thiếu tham số bắt buộc"));
            case MethodArgumentTypeMismatchException mismatch ->
                    List.of(new ApiError.FieldError(mismatch.getName(), "Kiểu dữ liệu không hợp lệ"));
            case HttpMessageNotReadableException ignored ->
                    List.of(new ApiError.FieldError("body", "Nội dung yêu cầu không hợp lệ"));
            case ResponseStatusException explicit -> explicit.getCause() == null && explicit.getReason() != null
                    ? List.of(new ApiError.FieldError("request", explicit.getReason())) : List.of();
            default -> List.of();
        };
    }
}
