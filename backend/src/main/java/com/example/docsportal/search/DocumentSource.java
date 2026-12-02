package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;

import java.util.List;

/**
 * Nguồn cung cấp danh sách tài liệu và bản đồ mã nguồn (code_map) cho module lập chỉ mục và tìm kiếm.
 */
public interface DocumentSource {

    /**
     * Tải danh sách tài liệu của một dự án tại commit cụ thể.
     */
    List<DocumentDto> loadDocuments(Long projectId, String commitSha);

    /**
     * Tải danh sách node trong code_map của một dự án tại commit cụ thể.
     */
    List<CodeMapNode> loadNodes(Long projectId, String commitSha);
}
