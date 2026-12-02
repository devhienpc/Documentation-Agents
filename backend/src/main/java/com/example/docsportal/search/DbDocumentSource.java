package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Bản cài đặt {@link DocumentSource} đọc từ MySQL (bảng documents, doc_specs, doc_source_nodes, code_map_nodes).
 * Hiện chỉ là khung giữ chỗ để làm song song khi schema/bảng DB hoàn thiện.
 */
@Component
@ConditionalOnProperty(name = "search.source", havingValue = "db")
public class DbDocumentSource implements DocumentSource {

    @Override
    public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
        // TODO: Truy vấn bảng documents, doc_specs và doc_source_nodes theo project_id (và commit_sha nếu cần)
        throw new UnsupportedOperationException("TODO: DbDocumentSource.loadDocuments chưa được cài đặt");
    }

    @Override
    public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
        // TODO: Truy vấn bảng code_map_nodes và node_calls theo project_id
        throw new UnsupportedOperationException("TODO: DbDocumentSource.loadNodes chưa được cài đặt");
    }
}
