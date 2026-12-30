package com.example.docsportal.api;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class InvalidFieldException extends ResponseStatusException {

    private final ApiError.FieldError fieldError;

    public InvalidFieldException(String field, String message) {
        super(HttpStatus.BAD_REQUEST);
        this.fieldError = new ApiError.FieldError(field, message);
    }

    ApiError.FieldError fieldError() {
        return fieldError;
    }
}
