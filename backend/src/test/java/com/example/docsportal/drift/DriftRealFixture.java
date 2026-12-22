package com.example.docsportal.drift;

import com.example.docsportal.dto.JobResult;
import com.example.docsportal.ingestion.IngestionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.List;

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
abstract class DriftRealFixture {

    static final String BASE =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    static final String HEAD =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    static final String AUTH_FILE =
            "server/routes/auth.js";

    static final String DOC_ID =
            "doc_fn_server_routes_auth_sign_token";

    static final String NODE_ID =
            "fn_server_routes_auth_sign_token";

    static final String OWNER = "NhuPhuc205";
    static final String REPO = "TodoAppCloud";
    static final String BRANCH = "eval-v2/D01-token-expiry";

    static final ObjectMapper MAPPER =
            new ObjectMapper().disable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES
            );

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    IngestionService ingestionService;

    long projectId;

    JobResult baseResult;
    JobResult headResult;

    static ObjectNode readRaw(String file) throws Exception {
        Path path = Path.of("..", "eval", "raw_results", file);

        if (!Files.exists(path)) {
            path = Path.of("eval", "raw_results", file);
        }

        return (ObjectNode) MAPPER.readTree(path.toFile());
    }

    @BeforeEach
    void seedRealFixture() throws Exception {

        var raw = readRaw("raw_result_58629bb.json");

        raw.put("job_id", "test-" + UUID.randomUUID());

        baseResult = MAPPER.treeToValue(raw, JobResult.class);

        headResult = MAPPER.treeToValue(
                readRaw("raw_result_D01.json"),
                JobResult.class
        );

        assertEquals(BASE, baseResult.commitSha());
        assertEquals(HEAD, headResult.commitSha());

        String url = "https://github.com/test/drift-"
                + UUID.randomUUID();

        jdbcTemplate.update("""
                INSERT INTO projects
                (repo_url, name, display_name, branch,
                 latest_commit_sha, status)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                url, "drift-test", "Drift Test",
                "master", BASE, "ready"
        );

        projectId = ingestionService.ingest(
                url, "drift-test", baseResult
        );

        jdbcTemplate.update("""
                UPDATE documents
                SET source_commit_sha = ?
                WHERE project_id = ?
                """, BASE, projectId);

        assertEquals(188, baseResult.codeMap().size());
        assertEquals(189, baseResult.documents().size());
    }

    int count(String table) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table
                        + " WHERE project_id = ?",
                Integer.class, projectId
        );
    }

    int count(String table, String sha) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table
                        + " WHERE project_id = ? AND commit_sha = ?",
                Integer.class, projectId, sha
        );
    }

    String markdown(String docId) {
        return jdbcTemplate.queryForObject("""
                SELECT markdown FROM documents
                WHERE project_id = ? AND doc_id = ?
                """, String.class, projectId, docId);
    }

    List<String> mappings(String sha) {
        return jdbcTemplate.queryForList("""
                SELECT CONCAT(doc_id, ':', node_id)
                FROM doc_source_nodes
                WHERE project_id = ? AND commit_sha = ?
                ORDER BY doc_id, node_id
                """, String.class, projectId, sha);
    }
}