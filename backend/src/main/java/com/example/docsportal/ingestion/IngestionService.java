package com.example.docsportal.ingestion;

import com.example.docsportal.dto.JobResult;
import org.springframework.stereotype.Service;

/**
 * Service nạp dữ liệu JSON từ Nhóm 2.1 (documents, doc_specs, code_map_nodes, node_calls) vào MySQL.
 */
@Service
public class IngestionService {

    /**
     * Lưu toàn bộ kết quả phân tích của một job vào database.
     *
     * @param projectId ID dự án trong bảng projects
     * @param result    dữ liệu JobResult nhận từ Nhóm 2.1
     */
    public void ingest(Long projectId, JobResult result) {
        // TODO: Parse JobResult và lưu vào các bảng documents, doc_specs, code_map_nodes, node_calls
        throw new UnsupportedOperationException("TODO");
    }
}
