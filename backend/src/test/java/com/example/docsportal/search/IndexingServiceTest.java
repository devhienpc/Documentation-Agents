package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexingServiceTest {

    @Test
    void indexingTwiceIsIdempotentAndDoesNotDuplicateChunks() {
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
        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return List.of(doc1);
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return List.of(new CodeMapNode("node-1", "loginHandler", "auth.js", 9, 28, List.of("missing-call")));
            }
        };

        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        FakeEmbeddingService embeddingService = new FakeEmbeddingService(64);
        IndexingService indexingService = new IndexingService(source, new Chunker(3000), embeddingService, vectorStore);

        IndexingService.IndexStats firstRun = indexingService.indexProject(1L, "sha-1");
        IndexingService.IndexStats secondRun = indexingService.indexProject(1L, "sha-1");

        assertEquals(2, firstRun.totalChunks());
        assertEquals(2, secondRun.totalChunks());
        assertEquals(2, vectorStore.size(), "Chạy lập chỉ mục 2 lần liên tiếp không được tạo chunk trùng");
        assertTrue(secondRun.failedDocs().isEmpty());

        DocSearchService docSearchService = new DocSearchService(embeddingService, vectorStore, source);
        List<DocSearchService.DocSearchResult> hits = docSearchService.timTrongTaiLieu(1L, "sha-1", "POST /api/auth/login", 5);
        assertEquals(2, hits.size());
        assertEquals(1, hits.get(0).nodes().size(), "Bỏ qua an toàn node không tồn tại trong code_map");

        assertThrows(IllegalArgumentException.class, () -> docSearchService.timTrongTaiLieu(1L, "sha-1", "   ", 5));
    }

    @Test
    void failureInOneDocumentDoesNotAbortRemainingDocuments() {
        DocumentDto badDoc = new DocumentDto(null, "Bad", "bad.md", "", "", List.of(), List.of(new SpecItem("k", "v")));
        DocumentDto goodDoc = new DocumentDto("doc-ok", "Good", "ok.md", "", "", List.of(), List.of(new SpecItem("k", "v")));

        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return List.of(badDoc, goodDoc);
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return List.of();
            }
        };

        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        IndexingService indexingService = new IndexingService(source, new Chunker(3000), new FakeEmbeddingService(64), vectorStore);

        IndexingService.IndexStats stats = indexingService.indexProject(1L, "sha-1");
        assertEquals(2, stats.totalDocuments());
        assertEquals(1, stats.indexedDocuments());
        assertEquals(1, stats.failedDocs().size());
        assertEquals(1, vectorStore.size());
    }
}
