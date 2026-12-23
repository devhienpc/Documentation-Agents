package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexingServiceTest {

    @Test
    void incrementalIndexingTracksNewChangedSkippedAndDeletedChunks() {
        DocumentDto doc1 = new DocumentDto(
                "doc-auth-01",
                "Auth",
                "auth.md",
                "",
                "",
                List.of("node-1", "missing-node"),
                List.of(
                        new SpecItem("endpoint", "POST /api/auth/login"),
                        new SpecItem("auth_type", "JWT Bearer")
                )
        );
        DocumentDto doc2 = new DocumentDto(
                "doc-user-02",
                "User",
                "user.md",
                "",
                "",
                List.of("node-1"),
                List.of(
                        new SpecItem("endpoint", "GET /api/users/me")
                )
        );

        AtomicReference<List<DocumentDto>> currentDocs = new AtomicReference<>(List.of(doc1, doc2));
        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return currentDocs.get();
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return List.of(new CodeMapNode("node-1", "loginHandler", "auth.js", 9, 28, List.of("missing-call")));
            }
        };

        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        AtomicInteger embedCalls = new AtomicInteger(0);
        FakeEmbeddingService baseEmbedding = new FakeEmbeddingService(64);
        EmbeddingService countingEmbedding = new EmbeddingService() {
            @Override
            public float[] embed(String text) {
                return baseEmbedding.embed(text);
            }

            @Override
            public List<float[]> embedBatch(List<String> texts) {
                embedCalls.addAndGet(texts.size());
                return baseEmbedding.embedBatch(texts);
            }

            @Override
            public int dimension() {
                return baseEmbedding.dimension();
            }
        };

        IndexingService indexingService = new IndexingService(source, new Chunker(3000), countingEmbedding, vectorStore, 2);

        // Lần 1: 3 chunk mới (chia làm 2 lô kích thước 2 + 1)
        IndexingService.IndexStats firstRun = indexingService.indexProject(1L, "sha-1");
        assertEquals(2, firstRun.totalDocuments());
        assertEquals(3, firstRun.totalChunks());
        assertEquals(3, firstRun.newChunks());
        assertEquals(0, firstRun.changedChunks());
        assertEquals(0, firstRun.skippedChunks());
        assertEquals(0, firstRun.deletedChunks());
        assertEquals(3, embedCalls.get());
        assertEquals(3, vectorStore.size());

        // Lần 2 liên tiếp trên cùng dữ liệu: 0 chunk mới, 0 chunk đổi, không gọi lại embedBatch
        IndexingService.IndexStats secondRun = indexingService.indexProject(1L, "sha-1");
        assertEquals(3, secondRun.totalChunks());
        assertEquals(0, secondRun.newChunks(), "Chạy lần hai liên tiếp phải có 0 chunk mới");
        assertEquals(0, secondRun.changedChunks(), "Chạy lần hai liên tiếp phải có 0 chunk đổi");
        assertEquals(3, secondRun.skippedChunks(), "Toàn bộ 3 chunk không đổi phải được bỏ qua");
        assertEquals(0, secondRun.deletedChunks());
        assertEquals(3, embedCalls.get(), "Không được gọi embed lại cho các chunk không đổi");
        assertTrue(secondRun.failedDocs().isEmpty());

        // Lần 3: Sửa văn bản đúng 1 spec của doc1 -> đúng 1 chunk đổi, 2 chunk bỏ qua
        DocumentDto doc1Modified = new DocumentDto(
                "doc-auth-01",
                "Auth",
                "auth.md",
                "",
                "",
                List.of("node-1", "missing-node"),
                List.of(
                        new SpecItem("endpoint", "POST /api/auth/login"),
                        new SpecItem("auth_type", "JWT Bearer RS256")
                )
        );
        currentDocs.set(List.of(doc1Modified, doc2));
        IndexingService.IndexStats thirdRun = indexingService.indexProject(1L, "sha-1");
        assertEquals(0, thirdRun.newChunks());
        assertEquals(1, thirdRun.changedChunks(), "Sửa 1 spec phải có đúng 1 chunk đổi");
        assertEquals(2, thirdRun.skippedChunks());
        assertEquals(0, thirdRun.deletedChunks());
        assertEquals(4, embedCalls.get(), "Chỉ gọi nhúng lại đúng 1 chunk bị đổi");

        // Lần 4: Xóa doc2 (có 1 chunk) -> chunk của tài liệu biến mất phải bị xóa
        currentDocs.set(List.of(doc1Modified));
        IndexingService.IndexStats fourthRun = indexingService.indexProject(1L, "sha-1");
        assertEquals(1, fourthRun.totalDocuments());
        assertEquals(2, fourthRun.totalChunks());
        assertEquals(0, fourthRun.newChunks());
        assertEquals(0, fourthRun.changedChunks());
        assertEquals(2, fourthRun.skippedChunks());
        assertEquals(1, fourthRun.deletedChunks(), "Xóa tài liệu phải xóa đúng chunk của tài liệu đó");
        assertEquals(2, vectorStore.size());

        DocSearchService docSearchService = new DocSearchService(countingEmbedding, vectorStore, source);
        List<DocSearchService.DocSearchResult> hits = docSearchService.timTrongTaiLieu(1L, "sha-1", "POST /api/auth/login", 5);
        assertEquals(2, hits.size());
        assertEquals(1, hits.get(0).nodes().size(), "Bỏ qua an toàn node không tồn tại trong code_map");

        assertThrows(IllegalArgumentException.class, () -> docSearchService.timTrongTaiLieu(1L, "sha-1", "   ", 5));
    }

    @Test
    void failureInOneDocumentAndEmptySpecsDoNotAbortRemainingDocumentsAndBatchRetriesTransientError() {
        DocumentDto badDoc = new DocumentDto(null, "Bad", "bad.md", "", "", List.of(), List.of(new SpecItem("k", "v")));
        DocumentDto emptySpecDoc = new DocumentDto("doc-empty", "Empty", "empty.md", "# md", "", List.of(), List.of());
        DocumentDto goodDoc = new DocumentDto("doc-ok", "Good", "ok.md", "", "", List.of(), List.of(new SpecItem("k", "v")));

        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return List.of(badDoc, emptySpecDoc, goodDoc);
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return List.of();
            }
        };

        FakeEmbeddingService delegate = new FakeEmbeddingService(64);
        AtomicInteger attempts = new AtomicInteger(0);
        EmbeddingService flakyOnceEmbedding = new EmbeddingService() {
            @Override
            public float[] embed(String text) {
                return delegate.embed(text);
            }

            @Override
            public List<float[]> embedBatch(List<String> texts) {
                if (attempts.incrementAndGet() == 1) {
                    throw new RuntimeException("Lỗi tạm thời giả lập lần 1");
                }
                return delegate.embedBatch(texts);
            }

            @Override
            public int dimension() {
                return delegate.dimension();
            }
        };

        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        IndexingService indexingService = new IndexingService(source, new Chunker(3000), flakyOnceEmbedding, vectorStore, 32);

        IndexingService.IndexStats stats = indexingService.indexProject(1L, "sha-1");
        assertEquals(3, stats.totalDocuments());
        assertEquals(2, stats.indexedDocuments(), "Tài liệu rỗng specs vẫn được xử lý cảnh báo không tính là lỗi dừng");
        assertEquals(1, stats.failedDocs().size());
        assertEquals(1, stats.newChunks());
        assertEquals(1, vectorStore.size());
        assertEquals(2, attempts.get(), "Phải thử lại thành công khi gặp lỗi nhúng tạm thời");
    }

    @Test
    void changingChunkModeDeletesOrphanChunksAndFallbackMarkdownIndexesEmptySpecs() {
        DocumentDto multiSpecShort = new DocumentDto(
                "doc-short",
                "GET /api/health",
                "functions/health.md",
                "",
                null,
                List.of("n1"),
                List.of(
                        new SpecItem("Mục đích", "Kiểm tra."),
                        new SpecItem("Trả về", "200 OK.")
                )
        );
        DocumentDto mdOnly = new DocumentDto(
                "doc-md",
                "Helper",
                "functions/helper.md",
                "Chuẩn hóa chuỗi.",
                null,
                List.of("n2"),
                List.of()
        );
        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return List.of(multiSpecShort, mdOnly);
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return List.of(
                        new CodeMapNode("n1", "healthCheck", "server/index.js", 1, 10, List.of()),
                        new CodeMapNode("n2", "normalize", "server/util.js", 1, 5, List.of())
                );
            }
        };

        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        FakeEmbeddingService embedding = new FakeEmbeddingService(64);

        // Chế độ gốc: 2 chunk cho doc-short, bỏ qua doc-md
        IndexingService baseIndexer = new IndexingService(source, new Chunker(3000), embedding, vectorStore, 32);
        IndexingService.IndexStats stats1 = baseIndexer.indexProject(1L, "sha-x");
        assertEquals(2, stats1.totalChunks());
        assertEquals(2, vectorStore.size());

        // Bật merge-small + context-prefix + fallback-markdown -> dọn 2 chunk cũ, thêm 2 chunk mới
        Chunker tunedChunker = new Chunker(3000, 400, true, true, true);
        IndexingService tunedIndexer = new IndexingService(source, tunedChunker, embedding, vectorStore, 32);
        IndexingService.IndexStats stats2 = tunedIndexer.indexProject(1L, "sha-x");
        assertEquals(2, stats2.totalChunks());
        assertEquals(2, stats2.newChunks());
        assertEquals(2, stats2.deletedChunks(), "Chunk cũ không còn tồn tại phải bị dọn sạch");
        assertEquals(2, vectorStore.size());

        // Chạy lại lần 2 liên tiếp: idempotent
        IndexingService.IndexStats stats3 = tunedIndexer.indexProject(1L, "sha-x");
        assertEquals(0, stats3.newChunks());
        assertEquals(0, stats3.changedChunks());
        assertEquals(2, stats3.skippedChunks());
        assertEquals(0, stats3.deletedChunks());
    }
}
