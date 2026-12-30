package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Dịch vụ lập chỉ mục tài liệu của một dự án vào {@link VectorStore}.
 * Hỗ trợ:
 * <ul>
 *     <li>Lập chỉ mục tăng dần bằng {@code content_hash} (SHA-256): bỏ qua chunk không đổi, cập nhật chunk đổi, xóa chunk của tài liệu biến mất.</li>
 *     <li>Nhúng (embed) theo lô kích thước {@code search.index.batch-size} (mặc định 32), có thử lại và ghi log tiến độ.</li>
 *     <li>Cô lập lỗi từng tài liệu và ghi cảnh báo khi tài liệu không có {@code specs}.</li>
 * </ul>
 */
@Service
public class IndexingService {

    private static final Logger log = LoggerFactory.getLogger(IndexingService.class);
    private static final int DEFAULT_BATCH_SIZE = 32;
    private static final int MAX_BATCH_ATTEMPTS = 3;
    private static final long INITIAL_RETRY_BACKOFF_MS = 100L;

    private final DocumentSource documentSource;
    private final Chunker chunker;
    private final EmbeddingService embeddingService;
    private final VectorStore vectorStore;
    private final int batchSize;

    @Autowired
    public IndexingService(
            DocumentSource documentSource,
            Chunker chunker,
            EmbeddingService embeddingService,
            VectorStore vectorStore,
            @Value("${search.index.batch-size:32}") int batchSize
    ) {
        this.documentSource = documentSource;
        this.chunker = chunker;
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.batchSize = batchSize > 0 ? batchSize : DEFAULT_BATCH_SIZE;
    }

    /**
     * Constructor thuận tiện cho unit test (dùng kích thước lô mặc định 32).
     */
    public IndexingService(
            DocumentSource documentSource,
            Chunker chunker,
            EmbeddingService embeddingService,
            VectorStore vectorStore
    ) {
        this(documentSource, chunker, embeddingService, vectorStore, DEFAULT_BATCH_SIZE);
    }

    /**
     * Lỗi phát sinh khi lập chỉ mục một tài liệu cụ thể.
     */
    public record FailedDocError(String docId, String message) {
    }

    /**
     * Thống kê đầy đủ kết quả sau khi chạy lập chỉ mục dự án.
     */
    public record IndexStats(
            int totalDocuments,
            int indexedDocuments,
            int totalChunks,
            int newChunks,
            int changedChunks,
            int skippedChunks,
            int deletedChunks,
            int splitChunks,
            int maxChunkChars,
            long durationMs,
            List<FailedDocError> failedDocs
    ) {
    }

    /**
     * Lập chỉ mục toàn bộ tài liệu của dự án tại {@code commitSha}.
     */
    public IndexStats indexProject(Long projectId, String commitSha) {
        return indexProject(projectId, commitSha, (processed, total) -> {});
    }

    @FunctionalInterface
    public interface ChunkProgress {
        void update(int processed, int total);
    }

    public IndexStats indexProject(Long projectId, String commitSha, ChunkProgress progress) {
        if (projectId == null) {
            throw new IllegalArgumentException("projectId không được null");
        }
        if (commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException("commitSha không được để trống");
        }
        String cleanCommitSha = commitSha.trim();
        long startTime = System.currentTimeMillis();

        List<DocumentDto> documents = documentSource.loadDocuments(projectId, cleanCommitSha);
        Map<String, CodeMapNode> nodeIndex = Map.of();
        if (chunker.isContextPrefixEnabled()) {
            List<CodeMapNode> nodes = documentSource.loadNodes(projectId, cleanCommitSha);
            if (nodes != null && !nodes.isEmpty()) {
                nodeIndex = nodes.stream()
                        .filter(n -> n != null && n.nodeId() != null)
                        .collect(Collectors.toMap(CodeMapNode::nodeId, Function.identity(), (a, b) -> a, LinkedHashMap::new));
            }
        }
        vectorStore.ensureCollection(embeddingService.dimension());

        Map<String, String> existingHashes = vectorStore.findChunkHashes(projectId, cleanCommitSha);

        int indexedDocuments = 0;
        int totalChunks = 0;
        int splitChunks = 0;
        int maxChunkChars = 0;
        List<FailedDocError> failedDocs = new ArrayList<>();
        Set<String> failedDocIds = new LinkedHashSet<>();

        List<Chunk> allCurrentChunks = new ArrayList<>();
        Set<String> currentChunkIds = new LinkedHashSet<>();

        for (DocumentDto doc : documents) {
            String docId = doc != null ? doc.docId() : "unknown";
            try {
                if (doc == null || doc.docId() == null || doc.docId().isBlank()) {
                    throw new IllegalArgumentException("Tài liệu thiếu doc_id hợp lệ");
                }
                if ((doc.specs() == null || doc.specs().isEmpty()) && !chunker.isFallbackMarkdownEnabled()) {
                    log.warn("Tài liệu '{}' không có specs hoặc specs rỗng, bỏ qua không dừng lập chỉ mục.", doc.docId());
                    indexedDocuments++;
                    continue;
                }

                List<Chunk> docChunks = chunker.chunk(projectId, cleanCommitSha, doc, nodeIndex);
                for (Chunk c : docChunks) {
                    allCurrentChunks.add(c);
                    currentChunkIds.add(c.chunkId());
                    if (c.text().length() > maxChunkChars) {
                        maxChunkChars = c.text().length();
                    }
                }

                indexedDocuments++;
                totalChunks += docChunks.size();
                splitChunks += countSplitChunks(docChunks);
            } catch (Exception e) {
                log.error("Lỗi lập chỉ mục tài liệu '{}': {}", docId, e.getMessage(), e);
                failedDocs.add(new FailedDocError(docId, e.getMessage()));
                if (doc != null && doc.docId() != null && !doc.docId().isBlank()) {
                    failedDocIds.add(doc.docId());
                }
            }
        }

        int newChunks = 0;
        int changedChunks = 0;
        int skippedChunks = 0;
        List<Chunk> chunksToEmbed = new ArrayList<>();

        for (Chunk chunk : allCurrentChunks) {
            String existingHash = existingHashes.get(chunk.chunkId());
            if (existingHash == null) {
                newChunks++;
                chunksToEmbed.add(chunk);
            } else if (!chunk.contentHash().equals(existingHash)) {
                changedChunks++;
                chunksToEmbed.add(chunk);
            } else {
                skippedChunks++;
            }
        }

        // Nhúng và upsert theo lô (batchSize) kèm retry và ghi log tiến độ
        progress.update(skippedChunks, totalChunks);
        if (chunksToEmbed.isEmpty()) {
            log.info("Tiến độ lập chỉ mục [project={}, commit={}]: đã xử lý {}/{} chunk (0 chunk mới, 0 chunk đổi, {} chunk bỏ qua).",
                    projectId, cleanCommitSha, totalChunks, totalChunks, skippedChunks);
        } else {
            int totalToProcess = chunksToEmbed.size();
            for (int start = 0; start < totalToProcess; start += batchSize) {
                int end = Math.min(start + batchSize, totalToProcess);
                List<Chunk> batch = chunksToEmbed.subList(start, end);
                embedAndUpsertBatchWithRetry(batch);
                progress.update(skippedChunks + end, totalChunks);
                log.info("Tiến độ lập chỉ mục [project={}, commit={}]: đã xử lý {}/{} chunk cần cập nhật (tổng {} chunk).",
                        projectId, cleanCommitSha, end, totalToProcess, totalChunks);
            }
        }

        // Xóa các chunk của tài liệu đã biến mất hoặc mục spec đã bị gỡ bỏ (không xóa tài liệu bị lỗi tạm thời)
        List<String> obsoleteChunkIds = new ArrayList<>();
        for (String oldChunkId : existingHashes.keySet()) {
            if (!currentChunkIds.contains(oldChunkId)) {
                String ownerDocId = extractDocIdFromChunkId(oldChunkId);
                if (!failedDocIds.contains(ownerDocId)) {
                    obsoleteChunkIds.add(oldChunkId);
                }
            }
        }

        int deletedChunks = 0;
        if (!obsoleteChunkIds.isEmpty()) {
            vectorStore.deleteByChunkIds(projectId, cleanCommitSha, obsoleteChunkIds);
            deletedChunks = obsoleteChunkIds.size();
            log.info("Đã xóa {} chunk cũ không còn tồn tại trong dữ liệu [project={}, commit={}].",
                    deletedChunks, projectId, cleanCommitSha);
        }

        long durationMs = System.currentTimeMillis() - startTime;
        return new IndexStats(
                documents.size(),
                indexedDocuments,
                totalChunks,
                newChunks,
                changedChunks,
                skippedChunks,
                deletedChunks,
                splitChunks,
                maxChunkChars,
                durationMs,
                List.copyOf(failedDocs)
        );
    }

    private void embedAndUpsertBatchWithRetry(List<Chunk> batch) {
        List<String> texts = batch.stream().map(Chunk::text).toList();
        long backoffMs = INITIAL_RETRY_BACKOFF_MS;
        Exception lastEx = null;

        for (int attempt = 1; attempt <= MAX_BATCH_ATTEMPTS; attempt++) {
            try {
                List<float[]> vectors = embeddingService.embedBatch(texts);
                if (vectors == null || vectors.size() != batch.size()) {
                    throw new IllegalStateException("Số lượng vector trả về không khớp kích thước lô");
                }
                List<ChunkVector> chunkVectors = new ArrayList<>(batch.size());
                for (int i = 0; i < batch.size(); i++) {
                    chunkVectors.add(new ChunkVector(batch.get(i), vectors.get(i)));
                }
                vectorStore.upsert(chunkVectors);
                return;
            } catch (Exception ex) {
                lastEx = ex;
                if (attempt == MAX_BATCH_ATTEMPTS) {
                    break;
                }
                log.warn("Lỗi nhúng/lưu lô {} chunk (lần {}/{}), thử lại sau {} ms: {}",
                        batch.size(), attempt, MAX_BATCH_ATTEMPTS, backoffMs, ex.getMessage());
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("Bị ngắt khi chờ thử lại lập chỉ mục theo lô", ie);
                }
                backoffMs *= 2;
            }
        }
        throw new IllegalStateException("Không thể lập chỉ mục lô chunk sau " + MAX_BATCH_ATTEMPTS + " lần thử", lastEx);
    }

    private String extractDocIdFromChunkId(String chunkId) {
        if (chunkId == null) {
            return "";
        }
        int hashIdx = chunkId.indexOf('#');
        return hashIdx > 0 ? chunkId.substring(0, hashIdx) : chunkId;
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
