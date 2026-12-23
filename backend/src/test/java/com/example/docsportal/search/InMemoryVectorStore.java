package com.example.docsportal.search;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bản cài đặt {@link VectorStore} trong bộ nhớ dùng cho unit test (không gọi mạng).
 */
public class InMemoryVectorStore implements VectorStore {

    private final Map<String, ChunkVector> store = new LinkedHashMap<>();
    private int dimension;

    @Override
    public void ensureCollection(int dimension) {
        this.dimension = dimension;
    }

    @Override
    public void upsert(List<ChunkVector> vectors) {
        for (ChunkVector cv : vectors) {
            Chunk c = cv.chunk();
            store.put(keyOf(c.projectId(), c.commitSha(), c.chunkId()), cv);
        }
    }

    @Override
    public void deleteByDoc(Long projectId, String commitSha, String docId) {
        store.entrySet().removeIf(entry -> {
            Chunk c = entry.getValue().chunk();
            return projectId.equals(c.projectId())
                    && commitSha.equals(c.commitSha())
                    && docId.equals(c.docId());
        });
    }

    @Override
    public void deleteByChunkIds(Long projectId, String commitSha, Collection<String> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        for (String chunkId : chunkIds) {
            store.remove(keyOf(projectId, commitSha, chunkId));
        }
    }

    @Override
    public List<Chunk> findAllChunks(Long projectId, String commitSha) {
        List<Chunk> result = new ArrayList<>();
        for (ChunkVector cv : store.values()) {
            Chunk c = cv.chunk();
            if (projectId.equals(c.projectId()) && commitSha.equals(c.commitSha())) {
                result.add(c);
            }
        }
        return result;
    }

    @Override
    public List<VectorSearchHit> search(float[] queryVector, int k, VectorFilter filter) {
        if (filter == null || filter.projectId() == null || filter.commitSha() == null) {
            throw new IllegalArgumentException("VectorFilter bắt buộc phải có projectId và commitSha");
        }
        List<VectorSearchHit> hits = new ArrayList<>();
        for (ChunkVector cv : store.values()) {
            Chunk c = cv.chunk();
            if (!filter.projectId().equals(c.projectId()) || !filter.commitSha().equals(c.commitSha())) {
                continue;
            }
            if (filter.docId() != null && !filter.docId().isBlank() && !filter.docId().equals(c.docId())) {
                continue;
            }
            double score = cosine(queryVector, cv.vector());
            hits.add(new VectorSearchHit(c, score));
        }
        hits.sort(Comparator.comparingDouble(VectorSearchHit::score).reversed());
        return hits.stream().limit(k).toList();
    }

    int size() {
        return store.size();
    }

    int getDimension() {
        return dimension;
    }

    private String keyOf(Long projectId, String commitSha, String chunkId) {
        return projectId + "::" + commitSha + "::" + chunkId;
    }

    private double cosine(float[] a, float[] b) {
        double dot = 0.0;
        double normA = 0.0;
        double normB = 0.0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0.0 || normB == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
