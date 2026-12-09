package com.example.docsportal.search;

/**
 * Một kết quả trả về từ {@link VectorStore#search} kèm điểm tương đồng cosine.
 */
public record VectorSearchHit(Chunk chunk, double score) {
}
