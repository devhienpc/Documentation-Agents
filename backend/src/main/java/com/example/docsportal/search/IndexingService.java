package com.example.docsportal.search;

import com.example.docsportal.dto.DocumentDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Dịch vụ lập chỉ mục tài liệu của một dự án vào {@link VectorStore}.
 * Đảm bảo idempotent theo từng tài liệu và cô lập lỗi giữa các tài liệu.
 */
@Service
public class IndexingService {

    private static final Logger log = LoggerFactory.getLogger(IndexingService.class);

    private final DocumentSource documentSource;
    private final Chunker chunker;
    private final EmbeddingService embeddingService;
    private final VectorStore vectorStore;

    public IndexingService(
            DocumentSource documentSource,
            Chunker chunker,
            EmbeddingService embeddingService,
            VectorStore vectorStore
    ) {
        this.documentSource = documentSource;
        this.chunker = chunker;
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
    }

    /**
     * Lỗi phát sinh khi lập chỉ mục một tài liệu cụ thể.
     */
    public record FailedDocError(String docId, String message) {
    }

    /**
     * Thống kê kết quả sau khi chạy lập chỉ mục dự án.
     */
    public record IndexStats(
            int totalDocuments,
            int indexedDocuments,
            int totalChunks,
            int splitChunks,
            long durationMs,
            List<FailedDocError> failedDocs
    ) {
    }

    /**
     * Lập chỉ mục toàn bộ tài liệu của dự án tại {@code commitSha}.
     */
    public IndexStats indexProject(Long projectId, String commitSha) {
        long startTime = System.currentTimeMillis();
        List<DocumentDto> documents = documentSource.loadDocuments(projectId, commitSha);
        vectorStore.ensureCollection(embeddingService.dimension());

        int indexedDocuments = 0;
        int totalChunks = 0;
        int splitChunks = 0;
        List<FailedDocError> failedDocs = new ArrayList<>();

        for (DocumentDto doc : documents) {
            String docId = doc != null ? doc.docId() : "unknown";
            try {
                if (doc == null || doc.docId() == null || doc.docId().isBlank()) {
                    throw new IllegalArgumentException("Tài liệu thiếu doc_id hợp lệ");
                }
                List<Chunk> chunks = chunker.chunk(projectId, commitSha, doc);

                // Xóa điểm cũ của đúng (project_id, commit_sha, doc_id) để đảm bảo idempotent
                vectorStore.deleteByDoc(projectId, commitSha, docId);

                if (!chunks.isEmpty()) {
                    List<String> texts = chunks.stream().map(Chunk::text).toList();
                    List<float[]> vectors = embeddingService.embedBatch(texts);
                    List<ChunkVector> chunkVectors = new ArrayList<>(chunks.size());
                    for (int i = 0; i < chunks.size(); i++) {
                        chunkVectors.add(new ChunkVector(chunks.get(i), vectors.get(i)));
                    }
                    vectorStore.upsert(chunkVectors);
                }

                indexedDocuments++;
                totalChunks += chunks.size();
                splitChunks += countSplitChunks(chunks);
            } catch (Exception e) {
                log.error("Lỗi lập chỉ mục tài liệu '{}': {}", docId, e.getMessage(), e);
                failedDocs.add(new FailedDocError(docId, e.getMessage()));
            }
        }

        long durationMs = System.currentTimeMillis() - startTime;
        return new IndexStats(
                documents.size(),
                indexedDocuments,
                totalChunks,
                splitChunks,
                durationMs,
                List.copyOf(failedDocs)
        );
    }

    private int countSplitChunks(List<Chunk> chunks) {
        Map<Integer, Long> countsByPos = chunks.stream()
                .collect(Collectors.groupingBy(Chunk::position, Collectors.counting()));
        return countsByPos.values().stream()
                .filter(c -> c > 1)
                .mapToInt(Long::intValue)
                .sum();
    }
}
