package com.example.docsportal.search;

/**
 * Tham chiếu đầy đủ tới một node trong {@code code_map} kèm vị trí dòng chính xác.
 */
public record NodeRef(
        String nodeId,
        String name,
        String filePath,
        int startLine,
        int endLine,
        boolean resolved
) {
}
