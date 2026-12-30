package com.example.docsportal.client;

public class Group21JobFailedException extends UpstreamFailure {
    private static final java.util.regex.Pattern SAFE_TEXT = java.util.regex.Pattern.compile(
            "[\\p{L}\\p{M}\\p{N} .,!?()'_-]{1,240}");
    private static final java.util.regex.Pattern DIAGNOSTIC = java.util.regex.Pattern.compile(
            "(?i)\\b(?:exception|stack trace|traceback|bearer|authorization|password|passwd|secret|token|credential|api[ _-]?key|"
                    + "sql|jdbc|localhost)\\b|\\b[A-Za-z0-9_-]{24,}\\b|\\b[0-9]{1,3}(?:\\.[0-9]{1,3}){3}\\b");

    private final String jobId;
    private final String errorCode;
    private final String errorMessage;

    public Group21JobFailedException(String jobId, String errorCode, String errorMessage) {
        super(Kind.GROUP21_JOB_FAILED, "Job Nhóm 2.1 trả trạng thái thất bại", null);
        this.jobId = jobId;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage != null && !errorMessage.isBlank()
                && SAFE_TEXT.matcher(errorMessage).matches() && !DIAGNOSTIC.matcher(errorMessage).find()
                ? errorMessage : null;
    }

    public String jobId() { return jobId; }
    public String errorCode() { return errorCode; }
    public String errorMessage() { return publicMessage(); }

    @Override
    public String publicMessage() {
        return errorMessage == null ? super.publicMessage() : errorMessage;
    }
}
