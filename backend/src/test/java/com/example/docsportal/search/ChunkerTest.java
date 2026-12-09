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
}
