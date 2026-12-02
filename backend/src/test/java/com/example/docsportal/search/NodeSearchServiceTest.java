package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeSearchServiceTest {

    private DocumentSource stubSource(List<CodeMapNode> nodes) {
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

    @Test
    void ordersExactThenPrefixThenContainsWithoutDuplicates() {
        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("n3", "userLoginFlow", "b.js", 20, 30, List.of()),
                new CodeMapNode("n2", "loginHandler", "b.js", 10, 15, List.of()),
                new CodeMapNode("n1", "Login", "c.js", 5, 8, List.of()),
                new CodeMapNode("n2", "loginHandler", "b.js", 10, 15, List.of()), // trùng node_id
                new CodeMapNode("n4", "loginAsync", "a.js", 1, 9, List.of())
        );

        NodeSearchService service = new NodeSearchService(stubSource(nodes));
        List<CodeMapNode> results = service.findNodes(1L, "sha", "login", null, 10);

        assertEquals(4, results.size(), "Không được trả trùng node_id");
        assertEquals("n1", results.get(0).nodeId(), "Khớp chính xác đứng đầu");
        assertEquals("n4", results.get(1).nodeId(), "Bắt đầu bằng 'login', file a.js trước b.js");
        assertEquals("n2", results.get(2).nodeId(), "Bắt đầu bằng 'login', file b.js");
        assertEquals("n3", results.get(3).nodeId(), "Chứa 'login' đứng sau");
    }

    @Test
    void percentAndUnderscoreAreNotTreatedAsWildcards() {
        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("n1", "user_login", "a.js", 1, 5, List.of()),
                new CodeMapNode("n2", "userXlogin", "a.js", 6, 10, List.of()),
                new CodeMapNode("n3", "calc100%Rate", "b.js", 1, 5, List.of()),
                new CodeMapNode("n4", "calc100Rate", "b.js", 6, 10, List.of())
        );

        NodeSearchService service = new NodeSearchService(stubSource(nodes));

        List<CodeMapNode> underscoreMatches = service.findNodes(1L, "sha", "user_login", null, 10);
        assertEquals(1, underscoreMatches.size());
        assertEquals("n1", underscoreMatches.get(0).nodeId());

        List<CodeMapNode> percentMatches = service.findNodes(1L, "sha", "100%", null, 10);
        assertEquals(1, percentMatches.size());
        assertEquals("n3", percentMatches.get(0).nodeId());

        assertEquals("a\\_b\\%c\\\\d", NodeSearchService.escapeLike("a_b%c\\d"));
    }

    @Test
    void findFilesGroupsByFilePathWithNodeCount() {
        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("n1", "fn1", "server/routes/auth.js", 1, 5, List.of()),
                new CodeMapNode("n2", "fn2", "server/routes/auth.js", 6, 10, List.of()),
                new CodeMapNode("n3", "fn3", "server/routes/user.js", 1, 5, List.of())
        );

        NodeSearchService service = new NodeSearchService(stubSource(nodes));
        List<NodeSearchService.FileMatch> files = service.findFiles(1L, "sha", "routes", 10);

        assertEquals(2, files.size());
        assertTrue(files.stream().anyMatch(f -> f.filePath().equals("server/routes/auth.js") && f.nodeCount() == 2));
        assertTrue(files.stream().anyMatch(f -> f.filePath().equals("server/routes/user.js") && f.nodeCount() == 1));
    }
}
