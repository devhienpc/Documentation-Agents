package com.example.docsportal.search;

import java.util.List;

/**
 * Kết quả tìm kiếm một node trong {@code code_map}, kèm loại khớp ({@code EXACT | PREFIX | CONTAINS})
 * và danh sách lời gọi hàm đi ra từ node đó.
 */
public record NodeHit(
        NodeRef node,
        String matchType,
        List<CallRef> calls
) {
    public NodeHit {
        calls = calls != null ? List.copyOf(calls) : List.of();
    }
}
