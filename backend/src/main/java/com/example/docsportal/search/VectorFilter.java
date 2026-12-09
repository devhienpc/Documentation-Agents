package com.example.docsportal.search;

/**
 * Bộ lọc bắt buộc theo {@code projectId} và {@code commitSha}, tùy chọn lọc thêm {@code docId}.
 */
public record VectorFilter(Long projectId, String commitSha, String docId) {
}
