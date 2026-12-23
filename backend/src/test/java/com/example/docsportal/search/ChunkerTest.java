package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkerTest {

    @Test
    void shortSpecProducesSingleChunkWithFullMetadata() {
        Chunker chunker = new Chunker(3000);
        DocumentDto doc = new DocumentDto(
                "doc-1",
                "Auth Docs",
                "auth/login.md",
                "# Ignored markdown",
                "graph TD",
                List.of("node-1", "node-2"),
                List.of(new SpecItem("endpoint", "POST /api/auth/login"))
        );

        List<Chunk> chunks = chunker.chunk(10L, "sha-abc", doc);

        assertEquals(1, chunks.size());
        Chunk c = chunks.get(0);
        assertEquals("doc-1#0#0", c.chunkId());
        assertEquals(10L, c.projectId());
        assertEquals("sha-abc", c.commitSha());
        assertEquals("doc-1", c.docId());
        assertEquals("Auth Docs", c.docTitle());
        assertEquals("endpoint", c.specKey());
        assertEquals(0, c.position());
        assertEquals(0, c.part());
        assertEquals(List.of("node-1", "node-2"), c.sourceNodeIds());
        assertEquals("endpoint: POST /api/auth/login", c.text());
    }

    @Test
    void longSpecSplitsByListItemsAndKeepsKeyPrefix() {
        Chunker chunker = new Chunker(60);
        String longValue = "- Dòng kiểm tra thứ nhất khá dài\n- Dòng kiểm tra thứ hai khá dài\n- Dòng kiểm tra thứ ba";
        DocumentDto doc = new DocumentDto(
                "doc-2",
                "Validation",
                "auth/val.md",
                "",
                "",
                List.of("node-1"),
                List.of(new SpecItem("Validation", longValue))
        );

        List<Chunk> chunks = chunker.chunk(1L, "sha-1", doc);

        assertTrue(chunks.size() >= 2, "Spec dài phải được tách thành nhiều chunk");
        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            assertEquals("doc-2#0#" + i, c.chunkId());
            assertEquals(i, c.part());
            assertTrue(c.text().startsWith("Validation: "), "Mỗi phần tách ra phải có tiền tố key");
            assertTrue(c.text().length() <= 60, "Độ dài chunk không vượt quá maxChars");
        }
    }

    @Test
    void documentWithoutSpecsReturnsEmptyList() {
        Chunker chunker = new Chunker(3000);
        DocumentDto nullSpecs = new DocumentDto("doc-empty-1", "Empty", "a.md", "# md", "", List.of(), null);
        DocumentDto emptySpecs = new DocumentDto("doc-empty-2", "Empty", "b.md", "# md", "", List.of(), List.of());

        assertTrue(chunker.chunk(1L, "sha", nullSpecs).isEmpty());
        assertTrue(chunker.chunk(1L, "sha", emptySpecs).isEmpty());
    }

    @Test
    void sampleResultJsonProducesExpectedChunksAndValidSourceNodeIds() {
        JsonFileDocumentSource source = new JsonFileDocumentSource(new ObjectMapper(), "mock-2.1/result_1.json");
        Chunker chunker = new Chunker(3000);

        List<DocumentDto> docs = source.loadDocuments(1L, "a1b2c3d4e5f678901234567890abcdef12345678");
        List<CodeMapNode> nodes = source.loadNodes(1L, "a1b2c3d4e5f678901234567890abcdef12345678");
        Set<String> validNodeIds = nodes.stream().map(CodeMapNode::nodeId).collect(Collectors.toSet());

        List<Chunk> allChunks = docs.stream()
                .flatMap(d -> chunker.chunk(1L, "a1b2c3d4e5f678901234567890abcdef12345678", d).stream())
                .toList();

        int totalSpecs = docs.stream().mapToInt(d -> d.specs().size()).sum();
        assertTrue(!docs.isEmpty(), "File JSON mẫu phải có ít nhất một tài liệu");
        assertTrue(allChunks.size() >= totalSpecs, "Số chunk sinh ra phải >= tổng số spec");
        for (Chunk chunk : allChunks) {
            assertTrue(validNodeIds.containsAll(chunk.sourceNodeIds()),
                    "Tất cả source_node_ids của chunk phải tồn tại trong code_map");
        }
    }

    @Test
    void contextPrefixAddsTitleFilePathAndUpToThreeFunctionNames() {
        Chunker chunker = new Chunker(3000, 400, true, false, false);
        DocumentDto doc = new DocumentDto(
                "doc-fn-1",
                "POST /api/auth/login",
                "functions/auth/login.md",
                "Markdown body",
                null,
                List.of("n1", "n2", "n3", "n4"),
                List.of(new SpecItem("Mục đích", "Xác thực người dùng."))
        );
        java.util.Map<String, CodeMapNode> nodes = java.util.Map.of(
                "n1", new CodeMapNode("n1", "loginHandler", "server/routes/auth.js", 10, 30, List.of()),
                "n2", new CodeMapNode("n2", "verifyPass", "server/routes/auth.js", 31, 45, List.of()),
                "n3", new CodeMapNode("n3", "signToken", "server/routes/auth.js", 46, 60, List.of()),
                "n4", new CodeMapNode("n4", "fourthIgnored", "server/routes/auth.js", 61, 70, List.of())
        );

        List<Chunk> chunks = chunker.chunk(1L, "sha-1", doc, nodes);

        assertEquals(1, chunks.size());
        assertEquals(
                "POST /api/auth/login | server/routes/auth.js | loginHandler, verifyPass, signToken\nMục đích: Xác thực người dùng.",
                chunks.get(0).text()
        );
    }

    @Test
    void mergeSmallCombinesShortSpecsIntoOneChunkKeepingKeyLabels() {
        Chunker chunker = new Chunker(3000, 400, false, true, false);
        DocumentDto doc = new DocumentDto(
                "doc-short",
                "GET /api/health",
                "functions/health.md",
                "",
                null,
                List.of("n-health"),
                List.of(
                        new SpecItem("Mục đích", "Kiểm tra server."),
                        new SpecItem("Trả về", "HTTP 200 JSON.")
                )
        );

        List<Chunk> chunks = chunker.chunk(1L, "sha-1", doc, java.util.Map.of());

        assertEquals(1, chunks.size(), "Các spec ngắn phải được gộp thành 1 chunk");
        Chunk c = chunks.get(0);
        assertEquals("doc-short#merged#0", c.chunkId());
        assertEquals("Mục đích: Kiểm tra server.\nTrả về: HTTP 200 JSON.", c.text());
        assertEquals("Mục đích, Trả về", c.specKey());
        assertEquals(List.of("n-health"), c.sourceNodeIds());
        assertEquals("functions/health.md", c.docPath());
    }

    @Test
    void fallbackMarkdownIndexesEmptySpecsAndSkipsMarkdownWhenSpecsExist() {
        Chunker chunker = new Chunker(3000, 400, false, false, true);
        DocumentDto noSpecs = new DocumentDto(
                "doc-md-only",
                "Helper",
                "functions/helper.md",
                "Hàm tiện ích chuẩn hóa chuỗi email.",
                null,
                List.of("n-helper"),
                List.of()
        );
        DocumentDto hasSpecs = new DocumentDto(
                "doc-with-specs",
                "Login",
                "functions/login.md",
                "MARKDOWN_SHOULD_NOT_BE_INDEXED",
                null,
                List.of("n-login"),
                List.of(new SpecItem("Mục đích", "Đăng nhập."))
        );

        List<Chunk> mdChunks = chunker.chunk(1L, "sha-1", noSpecs, java.util.Map.of());
        assertEquals(1, mdChunks.size());
        assertEquals("markdown", mdChunks.get(0).specKey());
        assertEquals("Hàm tiện ích chuẩn hóa chuỗi email.", mdChunks.get(0).text());
        assertEquals("doc-md-only#md#0", mdChunks.get(0).chunkId());

        List<Chunk> specChunks = chunker.chunk(1L, "sha-1", hasSpecs, java.util.Map.of());
        assertEquals(1, specChunks.size());
        assertEquals("Mục đích", specChunks.get(0).specKey());
        assertTrue(!specChunks.get(0).text().contains("MARKDOWN_SHOULD_NOT_BE_INDEXED"));
    }
}
