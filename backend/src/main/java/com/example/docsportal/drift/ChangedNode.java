package com.example.docsportal.drift;

/**
 * Thông tin một node mã nguồn (hàm/lớp) bị ảnh hưởng bởi thay đổi code.
 */
public record ChangedNode(
        String nodeId,
        String name,
        String filePath,
        int startLine,
        int endLine
) {
}
