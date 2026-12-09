package com.example.docsportal.search;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

    /**
     * Tải toàn bộ chunk (chỉ payload, không cần vector) của một dự án và commit từ Vector DB.
     */
    default List<Chunk> findAllChunks(Long projectId, String commitSha) {
        return List.of();
    }

    /**
     * Tải bảng ánh xạ {@code chunk_id -> content_hash} hiện có trong Vector DB cho {@code (projectId, commitSha)}.
     */
    default Map<String, String> findChunkHashes(Long projectId, String commitSha) {
        Map<String, String> hashes = new LinkedHashMap<>();
        for (Chunk chunk : findAllChunks(projectId, commitSha)) {
            hashes.put(chunk.chunkId(), chunk.contentHash() != null ? chunk.contentHash() : "");
        }
        return hashes;
    }

    /**
     * Xóa danh sách chunk cụ thể theo {@code chunkId} thuộc {@code (projectId, commitSha)}.
     */
    default void deleteByChunkIds(Long projectId, String commitSha, Collection<String> chunkIds) {
        // Các bản cài đặt hỗ trợ lập chỉ mục tăng dần sẽ ghi đè phương thức này
    }
}
