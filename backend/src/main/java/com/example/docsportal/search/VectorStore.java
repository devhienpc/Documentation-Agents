package com.example.docsportal.search;

import java.util.List;

/**
 * Giao diện lưu trữ và tìm kiếm vector theo khoảng cách cosine.
 */
public interface VectorStore {

    /**
     * Đảm bảo collection đã tồn tại với số chiều và độ đo cosine phù hợp.
     */
    void ensureCollection(int dimension);

    /**
     * Ghi hoặc cập nhật danh sách vector kèm payload metadata.
     */
    void upsert(List<ChunkVector> vectors);

    /**
     * Xóa toàn bộ điểm thuộc một tài liệu cụ thể (đảm bảo lập chỉ mục idempotent).
     */
    void deleteByDoc(Long projectId, String commitSha, String docId);

    /**
     * Tìm kiếm top-k vector gần nhất, bắt buộc lọc theo project_id và commit_sha.
     */
    List<VectorSearchHit> search(float[] queryVector, int k, VectorFilter filter);
}
