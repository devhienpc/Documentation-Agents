package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatAgentServiceV2Test {

    private static final String SHA = "sha-1";
    private static final String CODE = "const a = 1;\nfunction login() {\n  return a;\n}\n";

    private static SourceFileRepository repo() {
        return new SourceFileRepository(null) {
            @Override
            public Optional<StoredSourceFile> findFileContent(long projectId, String commitSha, String filePath) {
                if (SHA.equals(commitSha) && "server/routes/auth.js".equals(filePath)) {
                    return Optional.of(new StoredSourceFile(CODE, 4));
                }
                return Optional.empty();
            }

            @Override
            public Optional<String> findLatestCommitShaByProjectId(long projectId) {
                return Optional.of(SHA);
            }

            @Override
            public List<SourceFileHit> searchContent(long projectId, String commitSha, String keyword, int limit) {
                return List.of();
            }
        };
    }

    private static ChatAgentService service(LLMClient llm) {
        SourceFileRepository repo = repo();
        DocSearchService search = new DocSearchService(null, null, null) {
            @Override
            public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi, int k) {
                return List.of();
            }
        };
        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return List.of();
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return List.of(new CodeMapNode("n1", "login", "server/routes/auth.js", 2, 4, List.of()));
            }
        };
        return new ChatAgentService(llm, search, null, repo, source, null, new ObjectMapper(),
                null, null);
    }

    private static LLMClient scripted(List<String> replies, AtomicInteger counter) {
        return (system, user) -> replies.get(Math.min(counter.getAndIncrement(), replies.size() - 1));
    }

    @Test
    void v2UsesToolsThenReturnsVerifiedCitation() {
        AtomicInteger calls = new AtomicInteger();
        ChatAgentService s = service(scripted(List.of(
                "{\"tool\":\"tim_trong_tai_lieu\",\"args\":{\"query\":\"login\"}}",
                "{\"tool\":\"doc_lai_dong_code_goc\",\"args\":{\"file_path\":\"server/routes/auth.js\",\"start_line\":1,\"end_line\":4}}",
                "{\"answer\":\"Hàm login trả về a [server/routes/auth.js:2-4].\",\"citations\":[\"server/routes/auth.js:2-4\"],\"found\":true}"
        ), calls));

        ChatAgentService.ChatResponse r = s.ask(1L, null, SHA, "login ở đâu?");
        assertTrue(r.found());
        assertEquals("v2", r.promptVersion());
        assertEquals(2, r.toolCallsCount());
        assertNull(r.warning());
        assertEquals(1, r.citations().size());
        assertEquals(3, calls.get());
    }

    @Test
    void v2DropsWrongCitationsAfterTwoVerifyRoundsAndWarns() {
        AtomicInteger calls = new AtomicInteger();
        ChatAgentService s = service(scripted(List.of(
                "{\"answer\":\"Sai [server/routes/auth.js:2-99] và [x/y.js:1-2].\",\"citations\":[\"server/routes/auth.js:2-99\",\"x/y.js:1-2\"],\"found\":true}"
        ), calls));

        ChatAgentService.ChatResponse r = s.ask(1L, null, SHA, "login ở đâu?", "v2");
        assertTrue(r.found());
        assertTrue(r.citations().isEmpty());
        assertEquals(ChatAgentService.UNVERIFIED_WARNING, r.warning());
        assertEquals(2, r.unverifiedCitationsRemoved());
        assertEquals(3, calls.get()); // 1 lần đầu + 2 vòng tự kiểm tra
    }

    @Test
    void v2KeepsValidAndRemovesInvalidCitation() {
        AtomicInteger calls = new AtomicInteger();
        ChatAgentService s = service(scripted(List.of(
                "{\"answer\":\"A [server/routes/auth.js:2-4] B [x/y.js:1-2]\",\"citations\":[\"server/routes/auth.js:2-4\",\"x/y.js:1-2\"],\"found\":true}"
        ), calls));
        ChatAgentService.ChatResponse r = s.ask(1L, null, SHA, "q");
        assertEquals(1, r.citations().size());
        assertEquals("server/routes/auth.js", r.citations().get(0).filePath());
        assertFalse(r.answer().contains("x/y.js"));
        assertNotNull(r.warning());
    }

    @Test
    void v2TrapQuestionReturnsCanonicalNotFound() {
        ChatAgentService s = service(scripted(List.of(
                "{\"answer\":\"Có VNPay ở file abc\",\"citations\":[\"a.js:1-2\"],\"found\":false}"
        ), new AtomicInteger()));
        ChatAgentService.ChatResponse r = s.ask(1L, null, SHA, "VNPay ở đâu?");
        assertFalse(r.found());
        assertEquals(ChatAgentService.NOT_FOUND_MSG, r.answer());
        assertTrue(r.citations().isEmpty());
    }

    @Test
    void v2CapsToolCallsAtFiveAndNeverLeaksToolJson() {
        AtomicInteger calls = new AtomicInteger();
        ChatAgentService s = service(scripted(List.of(
                "{\"tool\":\"tim_trong_tai_lieu\",\"args\":{\"query\":\"x\"}}"
        ), calls));
        ChatAgentService.ChatResponse r = s.ask(1L, null, SHA, "q");
        assertEquals(ChatAgentService.MAX_TOOL_CALLS, r.toolCallsCount());
        assertFalse(r.found());
        assertFalse(r.answer().contains("\"tool\""));
    }

    @Test
    void verifierChecksFileAndLineRange() {
        CitationVerifier v = new CitationVerifier(repo());
        assertTrue(v.verify(1L, SHA, new ChatAgentService.Citation("server/routes/auth.js", 1, 4)).valid());
        assertFalse(v.verify(1L, SHA, new ChatAgentService.Citation("server/routes/auth.js", 0, 2)).valid());
        assertFalse(v.verify(1L, SHA, new ChatAgentService.Citation("server/routes/auth.js", 3, 2)).valid());
        assertFalse(v.verify(1L, SHA, new ChatAgentService.Citation("server/routes/auth.js", 1, 5)).valid());
        assertFalse(v.verify(1L, SHA, new ChatAgentService.Citation("nope.js", 1, 1)).valid());
        assertFalse(v.verify(1L, "other-sha", new ChatAgentService.Citation("server/routes/auth.js", 1, 1)).valid());
    }

    @Test
    void promptVersionValidation() {
        assertEquals("v2", ChatAgentService.normalizePromptVersion(null));
        assertEquals("v1", ChatAgentService.normalizePromptVersion("V1"));
        boolean threw = false;
        try {
            ChatAgentService.normalizePromptVersion("v9");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        assertTrue(threw);
        new ArrayList<>();
    }
}
