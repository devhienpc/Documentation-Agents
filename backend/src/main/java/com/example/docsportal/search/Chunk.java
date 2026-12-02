package com.example.docsportal.search;

import java.util.List;

/**
 * Đại diện cho một đoạn văn bản (chunk) được tách từ một phần tử spec của tài liệu,
 * kèm đầy đủ metadata phục vụ lưu trữ vào Vector DB và truy vết nguồn.
 */
public record Chunk(
        String chunkId,
        Long projectId,
        String commitSha,
        String docId,
        String docTitle,
        String specKey,
        int position,
        int part,
        List<String> sourceNodeIds,
        String text
) {
}
