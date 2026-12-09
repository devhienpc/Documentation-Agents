package com.example.docsportal.search;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử {@link SearchFacade}: {@code formatContext}, {@code searchDocs} (cảnh báo node thiếu),
 * {@code findNodes} và {@code findNodesByFile} trên DB thật (H2 chế độ MySQL) gồm thứ tự ưu tiên,
 * thoát ký tự {@code %}/{@code _} và cờ {@code CallRef.resolved}.
 */
class SearchFacadeTest {

    @Test
    void formatContextNeverCutsInsideItemAddsOmittedFooterAndPreservesExactLineNumbers() {
        NodeRef node1 = new NodeRef("fn_login", "loginHandler", "server/routes/auth.js", 9, 28, true);
        NodeRef node2 = new NodeRef("fn_jwt", "signToken", "server/utils/jwt.js", 5, 18, true);
        NodeRef node3 = new NodeRef("fn_me", "getUserProfile", "server/routes/user.js", 12, 25, true);

        DocHit hit1 = new DocHit(
                "doc-auth-01#0#0",
                "doc-auth-01",
                "Xác thực người dùng",
                "auth/login.md",
                "endpoint",
                "endpoint: POST /api/auth/login xác thực tài khoản và trả JWT",
                0.92,
                List.of(node1, node2)
        );
        DocHit hit2 = new DocHit(
                "doc-user-02#0#0",
                "doc-user-02",
                "Hồ sơ người dùng",
                "user/profile.md",
                "endpoint",
                "endpoint: GET /api/users/me trả thông tin hồ sơ người dùng hiện tại",
                0.85,
                List.of(node3)
        );
        DocHit hit3 = new DocHit(
                "doc-user-02#1#0",
                "doc-user-02",
                "Hồ sơ người dùng",
                "user/profile.md",
                "rate_limit",
                "rate_limit: Giới hạn tối đa 60 yêu cầu mỗi phút cho mỗi token",
                0.78,
                List.of(node3)
        );

        SearchFacade facade = new SearchFacade(
                new FakeEmbeddingService(64),
                new InMemoryVectorStore(),
                new DocumentSource() {
                    @Override
                    public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                        return List.of();
                    }

                    @Override
                    public List<com.example.docsportal.dto.CodeMapNode> loadNodes(Long projectId, String commitSha) {
                        return List.of();
                    }
                },
                new NodeSearchService(new DocumentSource() {
                    @Override
                    public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
                        return List.of();
                    }

                    @Override
                    public List<com.example.docsportal.dto.CodeMapNode> loadNodes(Long projectId, String commitSha) {
                        return List.of();
                    }
                })
        );

        // 1) Đủ maxChars: giữ toàn bộ 3 mục, không có dòng lược, số dòng khớp tuyệt đối với NodeRef
        String full = facade.formatContext(List.of(hit1, hit2, hit3), 5000);
        assertFalse(full.contains("kết quả bị lược"));
        assertTrue(full.contains("loginHandler (server/routes/auth.js:9-28)"));
        assertTrue(full.contains("signToken (server/utils/jwt.js:5-18)"));
        assertTrue(full.contains("getUserProfile (server/routes/user.js:12-25)"));

        // 2) Giới hạn chỉ vừa mục 1 + dòng lược: không cắt giữa mục 2, có "(còn 2 kết quả bị lược)"
        String onlyFirst = facade.formatContext(List.of(hit1), 5000);
        int budgetForOneItem = onlyFirst.length() + 40; // Đủ cho mục 1 + dòng lược, nhưng không đủ thêm mục 2
        String truncated = facade.formatContext(List.of(hit1, hit2, hit3), budgetForOneItem);

        assertTrue(truncated.length() <= budgetForOneItem, "Chuỗi sau khi cắt không được vượt quá maxChars");
        assertTrue(truncated.startsWith(onlyFirst), "Mục 1 phải được giữ nguyên vẹn, không cắt dở");
        assertFalse(truncated.contains("Hồ sơ người dùng"), "Mục 2 không được bị cắt dở một nửa vào chuỗi");
        assertTrue(truncated.endsWith("\n(còn 2 kết quả bị lược)"), "Phải có dòng thông báo số kết quả bị lược chính xác");
    }

    @Test
    void searchDocsDropsMissingSourceNodeWithWarningLogAndValidatesBlankQuery() {
        DriverManagerDataSource ds = createH2DataSource();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(ds);
        DbDocumentSourceCrossCheckTest.initMySqlCompatibleSchema(jdbc);

        jdbc.update("INSERT INTO projects (id, repo_url, name, latest_commit_sha, status) VALUES (1, 'https://example.com/a.git', 'a', 'sha-abc', 'ready')");
        jdbc.update("INSERT INTO documents (id, project_id, doc_id, title, path, source_node_ids) VALUES (10, 1, 'doc-auth-01', 'Auth Doc', 'modules/auth.md', CAST('[\"fn_real\", \"fn_ghost\"]' AS JSON))");
        jdbc.update("INSERT INTO doc_specs (document_id, spec_key, spec_value) VALUES (10, 'endpoint', 'POST /api/auth/login')");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (100, 1, 'fn_real', 'login', 'server/routes/auth.js', 14, 42)");

        DbDocumentSource dbSource = new DbDocumentSource(namedJdbc, new ObjectMapper());
        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        FakeEmbeddingService embeddingService = new FakeEmbeddingService(64);
        IndexingService indexingService = new IndexingService(dbSource, new Chunker(3000), embeddingService, vectorStore);
        indexingService.indexProject(1L, "sha-abc");

        NodeSearchService nodeSearchService = new NodeSearchService(dbSource, namedJdbc, "db");
        SearchFacade facade = new SearchFacade(embeddingService, vectorStore, dbSource, nodeSearchService);

        // Gắn ListAppender để xác minh log cảnh báo khi thiếu fn_ghost trong code_map
        Logger facadeLogger = (Logger) LoggerFactory.getLogger(SearchFacade.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        facadeLogger.addAppender(appender);

        try {
            List<DocHit> hits = facade.searchDocs(1L, "sha-abc", "POST /api/auth/login", 5);
            assertEquals(1, hits.size());
            DocHit hit = hits.get(0);
            assertEquals("doc-auth-01", hit.docId());
            assertEquals("modules/auth.md", hit.docPath());
            assertEquals(1, hit.sourceNodes().size(), "Node thiếu trong code_map phải bị loại khỏi sourceNodes");

            NodeRef ref = hit.sourceNodes().get(0);
            assertEquals("fn_real", ref.nodeId());
            assertEquals("login", ref.name());
            assertEquals("server/routes/auth.js", ref.filePath());
            assertEquals(14, ref.startLine());
            assertEquals(42, ref.endLine());
            assertTrue(ref.resolved());

            boolean loggedWarnForGhost = appender.list.stream()
                    .anyMatch(ev -> ev.getLevel() == Level.WARN && ev.getFormattedMessage().contains("fn_ghost"));
            assertTrue(loggedWarnForGhost, "Phải ghi log cảnh báo WARN khi node không tồn tại trong code_map");
        } finally {
            facadeLogger.detachAppender(appender);
        }

        assertThrows(IllegalArgumentException.class, () -> facade.searchDocs(1L, "sha-abc", "   ", 5));
    }

    @Test
    void findNodesInDbOrdersExactPrefixContainsEscapesWildcardsAndMarksUnresolvedCalls() {
        DriverManagerDataSource ds = createH2DataSource();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(ds);
        DbDocumentSourceCrossCheckTest.initMySqlCompatibleSchema(jdbc);

        jdbc.update("INSERT INTO projects (id, repo_url, name, latest_commit_sha, status) VALUES (1, 'https://example.com/b.git', 'b', 'sha-db', 'ready')");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (1, 1, 'n_contains', 'checkUserLogin', 'src/c.js', 20, 30)");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (2, 1, 'n_prefix', 'loginHandler', 'src/b.js', 10, 18)");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (3, 1, 'n_exact', 'login', 'server/routes/auth.js', 5, 12)");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (4, 1, 'n_under_1', 'user_login', 'src/u.js', 1, 4)");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (5, 1, 'n_under_2', 'userXlogin', 'src/u.js', 6, 9)");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (6, 1, 'n_pct_1', 'calc100%Tax', 'src/t.js', 1, 4)");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (7, 1, 'n_pct_2', 'calc100Tax', 'src/t.js', 6, 9)");

        // Gắn 1 call đã phân tích (callee_pk = 2) và 1 call chưa phân tích (callee_pk = NULL) cho n_exact
        jdbc.update("INSERT INTO node_calls (project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status) VALUES (1, 3, 'n_exact', 'n_prefix', 2, 'analyzed')");
        jdbc.update("INSERT INTO node_calls (project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status) VALUES (1, 3, 'n_exact', 'ext_bcrypt_compare', NULL, 'unparsed')");

        DbDocumentSource dbSource = new DbDocumentSource(namedJdbc, new ObjectMapper());
        NodeSearchService nodeSearchService = new NodeSearchService(dbSource, namedJdbc, "db");
        SearchFacade facade = new SearchFacade(new FakeEmbeddingService(64), new InMemoryVectorStore(), dbSource, nodeSearchService);

        List<NodeHit> hits = facade.findNodes(1L, "sha-db", "login", null, 10);
        assertEquals(5, hits.size());
        assertEquals("n_exact", hits.get(0).node().nodeId());
        assertEquals("EXACT", hits.get(0).matchType());
        assertEquals("n_prefix", hits.get(1).node().nodeId());
        assertEquals("PREFIX", hits.get(1).matchType());
        assertEquals("CONTAINS", hits.get(2).matchType());

        // Kiểm tra CallRef trên n_exact
        List<CallRef> exactCalls = hits.get(0).calls();
        assertEquals(2, exactCalls.size());
        assertEquals("n_prefix", exactCalls.get(0).calleeNodeId());
        assertEquals("loginHandler", exactCalls.get(0).calleeName());
        assertTrue(exactCalls.get(0).resolved());

        assertEquals("ext_bcrypt_compare", exactCalls.get(1).calleeNodeId());
        assertNull(exactCalls.get(1).calleeName());
        assertFalse(exactCalls.get(1).resolved(), "CallRef phải có resolved = false khi callee_pk NULL");

        // Kiểm tra escape '_' và '%' trong truy vấn SQL LIKE
        List<NodeHit> underHits = facade.findNodes(1L, "sha-db", "user_login", null, 10);
        assertEquals(1, underHits.size());
        assertEquals("n_under_1", underHits.get(0).node().nodeId());

        List<NodeHit> pctHits = facade.findNodes(1L, "sha-db", "100%", null, 10);
        assertEquals(1, pctHits.size());
        assertEquals("n_pct_1", pctHits.get(0).node().nodeId());

        // Kiểm tra findNodesByFile
        List<NodeHit> fileHits = facade.findNodesByFile(1L, "sha-db", "auth.js", 10);
        assertEquals(1, fileHits.size());
        assertEquals("n_exact", fileHits.get(0).node().nodeId());
        assertEquals("CONTAINS", fileHits.get(0).matchType());
    }

    @Test
    void debugControllerReturns400OnBlankQueryAnd200OnValidRequests() throws Exception {
        DriverManagerDataSource ds = createH2DataSource();
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(ds);
        DbDocumentSourceCrossCheckTest.initMySqlCompatibleSchema(jdbc);

        jdbc.update("INSERT INTO projects (id, repo_url, name, latest_commit_sha, status) VALUES (1, 'https://example.com/c.git', 'c', 'sha-ctrl', 'ready')");
        jdbc.update("INSERT INTO documents (id, project_id, doc_id, title, path, source_node_ids) VALUES (10, 1, 'doc-1', 'Auth', 'auth.md', CAST('[\"fn_login\"]' AS JSON))");
        jdbc.update("INSERT INTO doc_specs (document_id, spec_key, spec_value) VALUES (10, 'endpoint', 'POST /api/auth/login')");
        jdbc.update("INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (100, 1, 'fn_login', 'login', 'server/routes/auth.js', 9, 28)");

        DbDocumentSource dbSource = new DbDocumentSource(namedJdbc, new ObjectMapper());
        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        FakeEmbeddingService embeddingService = new FakeEmbeddingService(64);
        IndexingService indexingService = new IndexingService(dbSource, new Chunker(3000), embeddingService, vectorStore);
        NodeSearchService nodeSearchService = new NodeSearchService(dbSource, namedJdbc, "db");
        SearchFacade facade = new SearchFacade(embeddingService, vectorStore, dbSource, nodeSearchService);

        SearchDebugController controller = new SearchDebugController(indexingService, facade, dbSource);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        mockMvc.perform(post("/api/projects/1/index").param("commitSha", "sha-ctrl"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newChunks").value(1))
                .andExpect(jsonPath("$.changedChunks").value(0));

        mockMvc.perform(get("/api/projects/1/search/docs").param("q", "   "))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/projects/1/search/nodes").param("q", ""))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/projects/1/search/docs").param("q", "login").param("k", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].docId").value("doc-1"))
                .andExpect(jsonPath("$[0].sourceNodes[0].filePath").value("server/routes/auth.js"));

        mockMvc.perform(get("/api/projects/1/search/nodes").param("q", "auth.js"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].node.name").value("login"));
    }

    private DriverManagerDataSource createH2DataSource() {
        String dbName = "facade_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + dbName + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        dataSource.setDriverClassName("org.h2.Driver");
        return dataSource;
    }
}
