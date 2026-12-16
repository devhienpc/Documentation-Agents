package com.example.docsportal.drift;

/**
 * Giao ước phân loại mức độ lệch tài liệu khi mã nguồn thay đổi.
 */
public interface DriftClassifier {

    /**
     * Phân loại thay đổi trong {@code input} có làm tài liệu liên quan bị sai hoặc thiếu hay không.
     */
    DriftResult classify(DriftInput input);
}
