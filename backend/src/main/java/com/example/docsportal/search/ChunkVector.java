package com.example.docsportal.search;

/**
 * Cặp chunk và vector embedding tương ứng để lưu vào {@link VectorStore}.
 */
public record ChunkVector(Chunk chunk, float[] vector) {
}
