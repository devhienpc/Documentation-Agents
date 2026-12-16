package com.example.docsportal.drift;

import com.example.docsportal.dto.SpecItem;

import java.util.List;

/**
 * Ngữ cảnh một tài liệu kỹ thuật liên quan tới phần mã nguồn bị thay đổi.
 */
public record DocContext(
        String docId,
        String title,
        String path,
        List<SpecItem> specs,
        List<String> sourceNodeIds
) {
    public DocContext {
        specs = specs != null ? List.copyOf(specs) : List.of();
        sourceNodeIds = sourceNodeIds != null ? List.copyOf(sourceNodeIds) : List.of();
    }
}
