package com.example.docsportal.client;

public class Group21JobFailedException extends RuntimeException {
    private final String jobId;
    private final String errorCode;
    private final String errorMessage;

    public Group21JobFailedException(String jobId, String errorCode, String errorMessage) {
        super("Job 2.1 failed (" + errorCode + "): " + errorMessage);
        this.jobId = jobId;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
    }

    public String jobId() { return jobId; }
    public String errorCode() { return errorCode; }
    public String errorMessage() { return errorMessage; }
}