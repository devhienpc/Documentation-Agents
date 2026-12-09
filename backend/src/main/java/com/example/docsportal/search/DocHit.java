package com.example.docsportal.search;

import java.util.List;

/**
 * Kết quả tìm kiếm một đoạn tài liệu kỹ thuật từ Vector DB, kèm danh sách node mã nguồn liên quan
 * để tầng Chat sử dụng trực tiếp khi tạo prompt và trích dẫn.
 */
public record DocHit(
        String chunkId,
        String docId,
        String docTitle,
        String docPath,
        String specKey,
        String text,
        double score,
        List<NodeRef> sourceNodes
) {
    public DocHit {
        sourceNodes = sourceNodes != null ? List.copyOf(sourceNodes) : List.of();
    }
}
