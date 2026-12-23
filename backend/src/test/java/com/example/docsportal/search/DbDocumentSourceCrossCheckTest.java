package com.example.docsportal.search;

import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.ingestion.IngestionService;
import com.example.docsportal.ingestion.ProjectService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử đối chiếu chéo giữa {@link JsonFileDocumentSource} và {@link DbDocumentSource}
 * trên H2 chế độ MySQL với dữ liệu thật từ {@code mock-2.1/result_1.json}.
 */
class DbDocumentSourceCrossCheckTest {

    private ObjectMapper objectMapper;
    private JdbcTemplate jdbcTemplate;
    private NamedParameterJdbcTemplate namedJdbcTemplate;
    private IngestionService ingestionService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        String dbName = "crosscheck_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + dbName + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        dataSource.setDriverClassName("org.h2.Driver");

        jdbcTemplate = new JdbcTemplate(dataSource);
        namedJdbcTemplate = new NamedParameterJdbcTemplate(dataSource);

        initMySqlCompatibleSchema(jdbcTemplate);

        IngestionRepository ingestionRepository = new IngestionRepository(jdbcTemplate);
        ProjectService projectService = new ProjectService(ingestionRepository);
        ingestionService = new IngestionService(ingestionRepository, objectMapper, projectService);
    }

    @Test
    void jsonAndDbSourcesReturnIdenticalDocumentsSpecsAndNodes() throws Exception {
        Path samplePath = resolveSampleJson("mock-2.1/result_1.json");
        JobResult jobResult = objectMapper.readValue(samplePath.toFile(), JobResult.class);

        Long projectId = ingestionService.ingest(
                "https://github.com/LeMinhSang2k5/TodoAppCloud",
                "TodoAppCloud",
                jobResult
        );
        String commitSha = jobResult.commitSha();

        JsonFileDocumentSource jsonSource = new JsonFileDocumentSource(objectMapper, "mock-2.1/result_1.json");
        DbDocumentSource dbSource = new DbDocumentSource(namedJdbcTemplate, objectMapper);

        List<DocumentDto> jsonDocs = jsonSource.loadDocuments(projectId, commitSha);
        List<DocumentDto> dbDocs = dbSource.loadDocuments(projectId, commitSha);

        assertFalse(jsonDocs.isEmpty(), "Dữ liệu mẫu không được rỗng");
        assertEquals(jsonDocs.size(), dbDocs.size(), "Số lượng tài liệu giữa JSON và DB phải khớp tuyệt đối");

        int jsonSpecTotal = jsonDocs.stream().mapToInt(d -> d.specs().size()).sum();
        int dbSpecTotal = dbDocs.stream().mapToInt(d -> d.specs().size()).sum();
        assertEquals(jsonSpecTotal, dbSpecTotal, "Tổng số lượng spec giữa JSON và DB phải khớp tuyệt đối");

        Map<String, DocumentDto> dbDocMap = dbDocs.stream()
                .collect(Collectors.toMap(DocumentDto::docId, Function.identity()));
        for (DocumentDto jsonDoc : jsonDocs) {
            DocumentDto dbDoc = dbDocMap.get(jsonDoc.docId());
            assertTrue(dbDoc != null, "Thiếu tài liệu trong DB: " + jsonDoc.docId());
            assertEquals(jsonDoc.title(), dbDoc.title());
            assertEquals(jsonDoc.path(), dbDoc.path());
            assertEquals(jsonDoc.sourceNodeIds(), dbDoc.sourceNodeIds(),
                    "Danh sách source_node_ids phải khớp cho doc " + jsonDoc.docId());
            assertEquals(jsonDoc.specs(), dbDoc.specs(),
                    "Danh sách specs (đúng thứ tự position) phải khớp cho doc " + jsonDoc.docId());
        }

        List<CodeMapNode> jsonNodes = jsonSource.loadNodes(projectId, commitSha);
        List<CodeMapNode> dbNodes = dbSource.loadNodes(projectId, commitSha);

        assertEquals(jsonNodes.size(), dbNodes.size(), "Số lượng node trong code_map phải khớp tuyệt đối");

        Set<String> jsonNodeIds = jsonNodes.stream().map(CodeMapNode::nodeId).collect(Collectors.toSet());
        Set<String> dbNodeIds = dbNodes.stream().map(CodeMapNode::nodeId).collect(Collectors.toSet());
        assertEquals(jsonNodeIds, dbNodeIds, "Tập node_id giữa JSON và DB phải trùng khớp hoàn toàn");

        Map<String, CodeMapNode> dbNodeMap = dbNodes.stream()
                .collect(Collectors.toMap(CodeMapNode::nodeId, Function.identity()));
        for (CodeMapNode jsonNode : jsonNodes) {
            CodeMapNode dbNode = dbNodeMap.get(jsonNode.nodeId());
            assertEquals(jsonNode.name(), dbNode.name());
            assertEquals(jsonNode.filePath(), dbNode.filePath());
            assertEquals(jsonNode.startLine(), dbNode.startLine());
            assertEquals(jsonNode.endLine(), dbNode.endLine());
            assertEquals(jsonNode.calls(), dbNode.calls(),
                    "Danh sách calls phải khớp cho node " + jsonNode.nodeId());
        }

        // Kiểm tra lọc đúng theo commit_sha và project_id
        assertTrue(dbSource.loadDocuments(projectId, "wrong-commit-sha").isEmpty());
        assertTrue(dbSource.loadNodes(projectId, "wrong-commit-sha").isEmpty());
        assertTrue(dbSource.loadDocuments(projectId + 999, commitSha).isEmpty());
    }

    @Test
    void unresolvedCallWithNullCalleePkIsReturnedWithResolvedFalse() {
        jdbcTemplate.update(
                "INSERT INTO projects (id, repo_url, name, latest_commit_sha, status) VALUES (10, 'https://example.com/r.git', 'r', 'sha-10', 'ready')"
        );
        jdbcTemplate.update(
                "INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (101, 10, 'fn_caller', 'callerFn', 'src/a.js', 1, 10)"
        );
        jdbcTemplate.update(
                "INSERT INTO code_map_nodes (id, project_id, node_id, name, file_path, start_line, end_line) VALUES (102, 10, 'fn_known', 'knownFn', 'src/b.js', 5, 15)"
        );
        // Lời gọi 1: đã phân tích (callee_pk = 102)
        jdbcTemplate.update(
                "INSERT INTO node_calls (project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status) VALUES (10, 101, 'fn_caller', 'fn_known', 102, 'analyzed')"
        );
        // Lời gọi 2: chưa phân tích (callee_pk = NULL)
        jdbcTemplate.update(
                "INSERT INTO node_calls (project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status) VALUES (10, 101, 'fn_caller', 'fn_external_unparsed', NULL, 'unparsed')"
        );

        DbDocumentSource dbSource = new DbDocumentSource(namedJdbcTemplate, objectMapper);

        List<CodeMapNode> nodes = dbSource.loadNodes(10L, "sha-10");
        assertEquals(2, nodes.size());
        CodeMapNode caller = nodes.stream().filter(n -> n.nodeId().equals("fn_caller")).findFirst().orElseThrow();
        assertEquals(List.of("fn_known", "fn_external_unparsed"), caller.calls(),
                "Lời gọi có callee_pk NULL không được bỏ qua");

        Map<String, List<CallRef>> callMap = dbSource.loadNodeCalls(10L, "sha-10");
        List<CallRef> callerCalls = callMap.get("fn_caller");
        assertEquals(2, callerCalls.size());

        CallRef resolvedCall = callerCalls.get(0);
        assertEquals("fn_known", resolvedCall.calleeNodeId());
        assertEquals("knownFn", resolvedCall.calleeName());
        assertTrue(resolvedCall.resolved());

        CallRef unresolvedCall = callerCalls.get(1);
        assertEquals("fn_external_unparsed", unresolvedCall.calleeNodeId());
        assertNull(unresolvedCall.calleeName());
        assertFalse(unresolvedCall.resolved(), "callee_pk NULL phải có resolved = false");
    }

    static void initMySqlCompatibleSchema(JdbcTemplate jdbc) {
        jdbc.execute("""
                CREATE TABLE projects (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    repo_url VARCHAR(512) NOT NULL UNIQUE,
                    name VARCHAR(255) NOT NULL,
                    display_name VARCHAR(255) NULL,
                    branch VARCHAR(255) NOT NULL DEFAULT 'main',
                    latest_commit_sha VARCHAR(64),
                    current_commit_sha VARCHAR(64),
                    last_job_id VARCHAR(128),
                    status VARCHAR(32) NOT NULL DEFAULT 'pending',
                    last_analyzed_at TIMESTAMP NULL DEFAULT NULL,
                    created_by BIGINT NULL,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """);
        jdbc.execute("""
                CREATE TABLE analysis_jobs (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    job_id VARCHAR(128) NOT NULL,
                    job_kind VARCHAR(16) NOT NULL DEFAULT 'legacy',
                    commit_sha VARCHAR(64),
                    status VARCHAR(32) NOT NULL DEFAULT 'processing',
                    error_message TEXT NULL,
                    error_code VARCHAR(64) NULL,
                    raw_result LONGTEXT NULL,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE (project_id, job_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE documents (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    doc_id VARCHAR(128) NOT NULL,
                    title VARCHAR(512) NOT NULL,
                    path VARCHAR(512) NOT NULL,
                    markdown LONGTEXT,
                    mermaid_diagram TEXT,
                    source_node_ids JSON,
                    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    UNIQUE (project_id, doc_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE doc_specs (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    document_id BIGINT NOT NULL,
                    spec_key VARCHAR(255) NOT NULL,
                    spec_value TEXT NOT NULL
                )
                """);
        jdbc.execute("""
                CREATE TABLE code_map_nodes (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    node_id VARCHAR(128) NOT NULL,
                    name VARCHAR(255) NOT NULL,
                    file_path VARCHAR(512) NOT NULL,
                    start_line INT NOT NULL,
                    end_line INT NOT NULL,
                    UNIQUE (project_id, node_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE node_calls (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    caller_pk BIGINT NULL,
                    caller_node_id VARCHAR(128) NOT NULL,
                    callee_node_id VARCHAR(128) NOT NULL,
                    callee_pk BIGINT NULL,
                    analysis_status VARCHAR(32) NOT NULL DEFAULT 'analyzed',
                    UNIQUE (project_id, caller_node_id, callee_node_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE code_map_node_snapshots (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    commit_sha VARCHAR(64) NOT NULL,
                    node_id VARCHAR(128) NOT NULL,
                    name VARCHAR(255) NOT NULL,
                    file_path VARCHAR(512) NOT NULL,
                    start_line INT NOT NULL,
                    end_line INT NOT NULL,
                    UNIQUE (project_id, commit_sha, node_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE doc_source_nodes (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    project_id BIGINT NOT NULL,
                    commit_sha VARCHAR(64) NOT NULL,
                    doc_id VARCHAR(128) NOT NULL,
                    node_id VARCHAR(128) NOT NULL,
                    UNIQUE (project_id, commit_sha, doc_id, node_id)
                )
                """);
    }

    private Path resolveSampleJson(String rel) {
        Path direct = Path.of(rel);
        if (Files.exists(direct)) {
            return direct;
        }
        return Path.of("..").resolve(rel).normalize();
    }
}
