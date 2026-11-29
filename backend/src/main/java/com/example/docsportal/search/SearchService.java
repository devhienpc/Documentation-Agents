package com.example.docsportal.search;

import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Service thực hiện chunking, tạo embedding, lưu Qdrant và tìm kiếm hybrid search.
 */
@Service
public class SearchService {

    /**
     * Chia nhỏ tài liệu/mã nguồn thành chunks, tạo embedding và đồng bộ lên Qdrant.
     *
     * @param projectId ID dự án
     */
    public void indexProject(Long projectId) {
        // TODO: Chunk tài liệu & mã nguồn, gọi embedding và upsert vào Qdrant
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Tìm kiếm ngữ cảnh liên quan (kết hợp vector search trên Qdrant và keyword search).
     *
     * @param projectId ID dự án
     * @param query     câu truy vấn của người dùng
     * @param topK      số lượng đoạn ngữ cảnh trả về
     * @return danh sách đoạn văn bản/mã nguồn liên quan
     */
    public List<String> hybridSearch(Long projectId, String query, int topK) {
        // TODO: Thực hiện hybrid search và trả về danh sách chunk liên quan
        throw new UnsupportedOperationException("TODO");
    }
}
