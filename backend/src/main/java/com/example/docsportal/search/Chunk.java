package com.example.docsportal.search;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Đại diện cho một đoạn văn bản (chunk) được tách từ một phần tử spec của tài liệu,
 * kèm đầy đủ metadata và {@code contentHash} (SHA-256) phục vụ lập chỉ mục tăng dần vào Vector DB.
 */
public record Chunk(
        String chunkId,
        Long projectId,
        String commitSha,
        String docId,
        String docTitle,
        String docPath,
        String specKey,
        int position,
        int part,
        List<String> sourceNodeIds,
        String text,
        String contentHash
) {

    public Chunk {
        docPath = docPath != null ? docPath : "";
        sourceNodeIds = sourceNodeIds != null ? List.copyOf(sourceNodeIds) : List.of();
        contentHash = contentHash != null ? contentHash : computeContentHash(text);
    }

    /**
     * Constructor tương thích ngược 10 tham số cho mã nguồn và kiểm thử cũ.
     */
    public Chunk(
            String chunkId,
            Long projectId,
            String commitSha,
            String docId,
            String docTitle,
            String specKey,
            int position,
            int part,
            List<String> sourceNodeIds,
            String text
    ) {
        this(
                chunkId,
                projectId,
                commitSha,
                docId,
                docTitle,
                "",
                specKey,
                position,
                part,
                sourceNodeIds,
                text,
                computeContentHash(text)
        );
    }

    /**
     * Tính mã băm SHA-256 dạng hex chữ thường cho nội dung văn bản của chunk.
     */
    public static String computeContentHash(String text) {
        String safe = text != null ? text : "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(safe.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Thuật toán SHA-256 không khả dụng", e);
        }
    }
}
