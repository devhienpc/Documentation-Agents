package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatToolsServiceTest {

    private DocumentSource stubDocumentSource() {
        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("node-login", "loginHandler", "server/routes/auth.js", 9, 28, List.of("node-jwt", "node-missing")),
                new CodeMapNode("node-jwt", "signToken", "server/utils/jwt.js", 5, 18, List.of("node-deep")),
                new CodeMapNode("node-deep", "secretKey", "server/config/env.js", 1, 5, List.of())
        );
        return new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                return List.of();
            }

            @Override
            public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
                return nodes;
            }
        };
    }

    private SourceFileRepository stubSourceFileRepository() {
        return new SourceFileRepository((JdbcTemplate) null) {
            @Override
            public Optional<StoredSourceFile> findFileContent(long projectId, String commitSha, String filePath) {
                if (projectId == 1L && "sha-123".equals(commitSha) && "server/routes/auth.js".equals(filePath)) {
                    String content = "line1\nline2\nline3\nline4\nline5";
                    return Optional.of(new StoredSourceFile(content, 5));
                }
                return Optional.empty();
            }

            @Override
            public Optional<String> findLatestCommitShaByProjectId(long projectId) {
                return projectId == 1L ? Optional.of("sha-123") : Optional.empty();
            }
        };
    }

    @Test
    void timTrongTaiLieuDelegatesToDocSearchService() {
        DocSearchService fakeSearch = new DocSearchService(null, null, stubDocumentSource()) {
            @Override
            public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi, int k) {
                return List.of(new DocSearchResult(
                        "doc-auth-01#0#0", "doc-auth-01", "Auth", "endpoint",
                        "endpoint: POST /api/auth/login", 0.95, List.of("node-login"), List.of()
                ));
            }
        };

        ChatToolsService tools = new ChatToolsService(fakeSearch, stubDocumentSource(), stubSourceFileRepository());
        var hits = tools.timTrongTaiLieu(1L, "sha-123", "Endpoint đăng nhập?");

        assertEquals(1, hits.size());
        assertEquals("doc-auth-01", hits.get(0).docId());
    }

    @Test
    void xemFileLienKetTraversesCallsWithDefaultDepth1() {
        ChatToolsService tools = new ChatToolsService(null, stubDocumentSource(), stubSourceFileRepository());

        ChatToolsService.LinkedFileResult depth1 = tools.xemFileLienKet(1L, "sha-123", "node-login");
        assertTrue(depth1.found());
        assertEquals(1, depth1.maxDepth());
        assertEquals(2, depth1.calls().size());
        assertEquals("node-jwt", depth1.calls().get(0).calleeNodeId());
        assertEquals("analyzed", depth1.calls().get(0).status());
        assertEquals("node-missing", depth1.calls().get(1).calleeNodeId());
        assertEquals("unparsed", depth1.calls().get(1).status());

        ChatToolsService.LinkedFileResult depth2 = tools.xemFileLienKet(1L, "sha-123", "node-login", 2);
        assertEquals(3, depth2.calls().size());
        assertEquals("node-deep", depth2.calls().get(2).calleeNodeId());
    }

    @Test
    void docLaiDongCodeGocReadsFromSourceFilesAndFormatsLineNumbers() {
        ChatToolsService tools = new ChatToolsService(null, stubDocumentSource(), stubSourceFileRepository());

        ChatToolsService.SourceCodeLinesResult res = tools.docLaiDongCodeGoc(
                1L, null, "/server/routes/auth.js", 2, 4
        );

        assertTrue(res.found());
        assertEquals("sha-123", res.commitSha());
        assertEquals(2, res.startLine());
        assertEquals(4, res.endLine());
        assertTrue(res.numberedCode().contains("   2 | line2"));
        assertTrue(res.numberedCode().contains("   4 | line4"));

        ChatToolsService.SourceCodeLinesResult missing = tools.docLaiDongCodeGoc(
                1L, "sha-123", "not/exist.js", 1, 5
        );
        assertFalse(missing.found());
    }
}