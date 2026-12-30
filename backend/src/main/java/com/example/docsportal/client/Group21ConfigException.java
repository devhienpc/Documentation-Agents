package com.example.docsportal.client;

public class Group21ConfigException extends UpstreamFailure {
    public Group21ConfigException(String message, Throwable cause) {
        super(Kind.GROUP21_UNAVAILABLE, message, cause);
    }
    public Group21ConfigException(String message) {
        this(message, null);
    }
}
