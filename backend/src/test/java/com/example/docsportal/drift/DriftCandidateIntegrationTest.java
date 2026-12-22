package com.example.docsportal.drift;

import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import com.example.docsportal.code.DriftAnalysisService.AffectedNodeInfo;

import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL:jdbc:mysql://localhost:3306/docs_portal_main?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC}",
        "spring.datasource.username=${DB_USERNAME:docs_user}",
        "spring.datasource.password=${DB_PASSWORD:docs_password_example}",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none"
})
@Transactional
class DriftCandidateIntegrationTest {

    @Autowired
    private DriftCandidateService candidateService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long projectId;

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String D01_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String D04_SHA =
            "0b95b08c2196d7d12e46ae43387183a9b9adcfb3";

    private static final String D06_SHA =
            "f53fd029cecaccb0d944871728cb3bf134e68d0c";

    private static final String AUTH_FILE =
            "server/routes/auth.js";

    private static final String TOKEN_NODE =
            "fn_server_routes_auth_sign_token";

    private static final String REGISTER_NODE =
            "fn_server_routes_auth_post_api_auth_register";

    private static final String LOGIN_NODE =
            "fn_server_routes_auth_post_api_auth_login";

    private static final String DATABASE_NODE =
            "fn_server_routes_auth_ensure_database_ready";

    private static final String TOKEN_DOC =
            "doc_fn_server_routes_auth_sign_token";

    private static final String REGISTER_DOC =
            "doc_fn_server_routes_auth_post_api_auth_register";

    private static final String LOGIN_DOC =
            "doc_fn_server_routes_auth_post_api_auth_login";

    private static final String DATABASE_DOC =
            "doc_fn_server_routes_auth_ensure_database_ready";

    private static final String OVERVIEW_DOC =
            "doc_overview";

    @BeforeEach
    void setup() {

        String repoUrl =
                "https://github.com/test/drift-" + UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO projects (
                    repo_url,
                    name,
                    display_name,
                    branch,
                    latest_commit_sha,
                    status
                )
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                repoUrl,
                "drift-test",
                "Drift Integration Test",
                "master",
                BASE_SHA,
                "ready"
        );

        projectId = jdbcTemplate.queryForObject("""
                SELECT id
                FROM projects
                WHERE repo_url = ?
                """,
                Long.class,
                repoUrl
        );

        insertNode(TOKEN_NODE, "signToken", 9, 11);

        insertNode(
                DATABASE_NODE,
                "ensureDatabaseReady",
                13, 19
        );

        insertNode(REGISTER_NODE, "register", 22, 52);

        insertNode(LOGIN_NODE, "login", 55, 81);

        insertDocument(
                TOKEN_DOC,
                "Sign Token",
                "functions/auth/signToken.md",
                TOKEN_NODE
        );

        insertDocument(
                DATABASE_DOC,
                "Ensure Database Ready",
                "functions/auth/ensureDatabaseReady.md",
                DATABASE_NODE
        );

        insertDocument(
                REGISTER_DOC,
                "Register",
                "functions/auth/register.md",
                REGISTER_NODE
        );

        insertDocument(
                LOGIN_DOC,
                "Login",
                "functions/auth/login.md",
                LOGIN_NODE
        );

        insertDocument(
                OVERVIEW_DOC,
                "System Overview",
                "overview.md",
                null
        );

        Long documentId = jdbcTemplate.queryForObject("""
                SELECT id
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                Long.class,
                projectId,
                TOKEN_DOC
        );

        jdbcTemplate.update("""
                INSERT INTO doc_specs (
                    document_id,
                    spec_key,
                    spec_value
                )
                VALUES (?, ?, ?)
                """,
                documentId,
                "token_expiry",
                "7d"
        );
    }

    private void insertNode(
            String nodeId,
            String name,
            int startLine,
            int endLine
    ) {

        jdbcTemplate.update("""
                INSERT INTO code_map_node_snapshots (
                    project_id,
                    commit_sha,
                    node_id,
                    name,
                    file_path,
                    start_line,
                    end_line
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                projectId,
                BASE_SHA,
                nodeId,
                name,
                AUTH_FILE,
                startLine,
                endLine
        );
    }

    private void insertDocument(
            String docId,
            String title,
            String path,
            String nodeId
    ) {

        String sourceNodeIds = nodeId == null
                ? "[]"
                : "[\"" + nodeId + "\"]";

        jdbcTemplate.update("""
                INSERT INTO documents (
                    project_id,
                    doc_id,
                    title,
                    path,
                    markdown,
                    source_node_ids,
                    source_commit_sha
                )
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                projectId,
                docId,
                title,
                path,
                "# " + title,
                sourceNodeIds,
                BASE_SHA
        );

        if (nodeId != null) {

            jdbcTemplate.update("""
                    INSERT INTO doc_source_nodes (
                        project_id,
                        commit_sha,
                        doc_id,
                        node_id
                    )
                    VALUES (?, ?, ?, ?)
                    """,
                    projectId,
                    BASE_SHA,
                    docId,
                    nodeId
            );
        }
    }

    private String readPatch(String caseId)
            throws Exception {

        var path = java.nio.file.Path.of(
                "eval/patches/" + caseId + ".patch"
        );

        if (!java.nio.file.Files.isRegularFile(path)) {

            path = java.nio.file.Path.of("..")
                    .resolve(path);
        }

        return java.nio.file.Files.readString(path);
    }

    private DriftResult createResult(
            String baseSha,
            String caseSha,
            List<String> affectedDocIds,
            List<String> changedFiles,
            String diff
    ) {

        return new DriftResult(
                projectId,
                baseSha,
                caseSha,
                List.of(),
                affectedDocIds,
                changedFiles,
                diff
        );
    }

    @Test
    void directMapping_shouldKeepAffectedDocument()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                D01_SHA,
                List.of(TOKEN_DOC),
                List.of(AUTH_FILE),
                readPatch("D01")
        );

        var context =
                candidateService.prepareContext(result);

        assertTrue(
                context.candidateDocIds().contains(TOKEN_DOC)
        );

        assertEquals(
                List.of(TOKEN_DOC),
                context.affectedDocIds()
        );
    }

    @Test
    void newRoute_shouldFindCandidateByFile()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                D04_SHA,
                List.of(),
                List.of(AUTH_FILE),
                readPatch("D04")
        );

        var context =
                candidateService.prepareContext(result);

        assertTrue(context.affectedDocIds().isEmpty());

        assertEquals(
                Set.of(
                        TOKEN_DOC,
                        REGISTER_DOC,
                        LOGIN_DOC,
                        DATABASE_DOC,
                        OVERVIEW_DOC
                ),
                new HashSet<>(context.candidateDocIds())
        );
    }

    @Test
    void candidate_shouldContainDocumentSpecs()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                D04_SHA,
                List.of(),
                List.of(AUTH_FILE),
                readPatch("D04")
        );

        var context =
                candidateService.prepareContext(result);

        var document = context.documents()
                .stream()
                .filter(doc -> TOKEN_DOC.equals(doc.docId()))
                .findFirst()
                .orElseThrow();

        assertEquals("Sign Token", document.title());

        assertEquals(1, document.specs().size());

        assertEquals(
                "token_expiry",
                document.specs().get(0).key()
        );

        assertEquals(
                "7d",
                document.specs().get(0).value()
        );
    }

    @Test
    void duplicateMapping_shouldNotDuplicateDocument()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                D01_SHA,
                List.of(TOKEN_DOC),
                List.of(AUTH_FILE, AUTH_FILE),
                readPatch("D01")
        );

        var context =
                candidateService.prepareContext(result);

        long count = context.candidateDocIds()
                .stream()
                .filter(TOKEN_DOC::equals)
                .count();

        assertEquals(1L, count);

        assertEquals(
                context.candidateDocIds().size(),
                new HashSet<>(
                        context.candidateDocIds()
                ).size()
        );
    }

    @Test
    void sameCommit_shouldReturnEmptyCandidates() {

        var result = createResult(
                BASE_SHA,
                BASE_SHA,
                List.of(),
                List.of(),
                ""
        );

        var context =
                candidateService.prepareContext(result);

        assertTrue(context.candidateDocIds().isEmpty());

        assertTrue(context.documents().isEmpty());
    }

    @Test
    void unmappedFile_shouldReturnEmptyCandidates()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                "af07a42290d927c465c8d00734c869eafa77c108",
                List.of(),
                List.of("eval-note.txt"),
                readPatch("D09")
        );

        var context =
                candidateService.prepareContext(result);

        assertTrue(context.candidateDocIds().isEmpty());

        assertFalse(context.changedFiles().isEmpty());

        assertFalse(context.diff().isBlank());
    }

    @Test
    void wrongBase_shouldRejectDocumentContext()
            throws Exception {

        var result = createResult(
                "0".repeat(40),
                D04_SHA,
                List.of(),
                List.of(AUTH_FILE),
                readPatch("D04")
        );

        assertThrows(
                IllegalStateException.class,
                () -> candidateService.prepareContext(result)
        );
    }

    @Test
    void commentOutsideNode_shouldIncludeOverview()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                D06_SHA,
                List.of(),
                List.of(AUTH_FILE),
                readPatch("D06")
        );

        var context =
                candidateService.prepareContext(result);

        assertTrue(context.affectedDocIds().isEmpty());

        assertTrue(
                context.candidateDocIds().contains(OVERVIEW_DOC)
        );

        assertTrue(
                context.candidateDocIds().contains(TOKEN_DOC)
        );
    }

    @Test
    void unrelatedFile_shouldNotIncludeOverview()
            throws Exception {

        var result = createResult(
                BASE_SHA,
                "8d9c51b6590cb82ae8b110cc675c317da0d1650e",
                List.of(),
                List.of("README.md"),
                readPatch("D10")
        );

        var context =
                candidateService.prepareContext(result);

        assertFalse(
                context.candidateDocIds().contains(OVERVIEW_DOC)
        );

        assertTrue(context.candidateDocIds().isEmpty());
    }

    @Test
    void directNodeMapping_shouldOnlyIncludeAffectedDocument()
            throws Exception {

        Long nodePk = jdbcTemplate.queryForObject("""
            SELECT id
            FROM code_map_node_snapshots
            WHERE project_id = ?
              AND commit_sha = ?
              AND node_id = ?
            """,
                Long.class,
                projectId,
                BASE_SHA,
                TOKEN_NODE
        );

        assertNotNull(nodePk);

        var affectedNode = new AffectedNodeInfo(
                nodePk,
                TOKEN_NODE,
                "signToken",
                AUTH_FILE,
                9,
                11,
                "Changed token expiry at line 10"
        );

        var result = new DriftResult(
                projectId,
                BASE_SHA,
                D01_SHA,
                List.of(affectedNode),
                List.of(TOKEN_DOC),
                List.of(AUTH_FILE),
                readPatch("D01")
        );

        var context = candidateService.prepareContext(result);

        assertEquals(
                List.of(TOKEN_DOC),
                context.affectedDocIds()
        );

        assertEquals(
                List.of(TOKEN_DOC),
                context.candidateDocIds()
        );

        assertEquals(1, context.documents().size());

        assertEquals(
                TOKEN_DOC,
                context.documents().get(0).docId()
        );

        assertFalse(
                context.candidateDocIds().contains(REGISTER_DOC)
        );

        assertFalse(
                context.candidateDocIds().contains(LOGIN_DOC)
        );

        assertFalse(
                context.candidateDocIds().contains(DATABASE_DOC)
        );

        assertFalse(
                context.candidateDocIds().contains(OVERVIEW_DOC)
        );

        System.out.println(
                "PASS: D01 only maps to signToken document"
        );
    }
}