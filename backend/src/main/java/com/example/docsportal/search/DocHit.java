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
        List<NodeRef> sourceNodes,
        boolean expanded
) {
    public DocHit {
        sourceNodes = sourceNodes != null ? List.copyOf(sourceNodes) : List.of();
    }

    /**
     * Constructor tương thích ngược 8 tham số (mặc định {@code expanded = false}).
     */
    public DocHit(
            String chunkId,
            String docId,
            String docTitle,
            String docPath,
            String specKey,
            String text,
            double score,
            List<NodeRef> sourceNodes
    ) {
        this(chunkId, docId, docTitle, docPath, specKey, text, score, sourceNodes, false);
    }
}
