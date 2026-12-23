package com.example.docsportal.client;

public class Group21RequestException extends RuntimeException {

    private final int status;

    public Group21RequestException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
