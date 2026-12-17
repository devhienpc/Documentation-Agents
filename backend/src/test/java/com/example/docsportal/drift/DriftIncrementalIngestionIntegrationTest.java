
package com.example.docsportal.drift;

import com.example.docsportal.dto.JobResult;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL:jdbc:mysql://localhost:3306/docs_portal?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC}",
        "spring.datasource.username=${DB_USERNAME:docs_user}",
        "spring.datasource.password=${DB_PASSWORD:docs_password_example}",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none",
        "group21.base-url=http://localhost:3000",
        "group21.api-key=mock-api-key-example"
})
@Transactional
class DriftIncrementalIngestionIntegrationTest {

    @Autowired
    private DriftUpdateService updateService;

    @Autowired
    private DriftIncrementalIngestionService ingestionService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final long PROJECT_ID = 1L;

    private static final String DOC_ID =
            "doc_module_feature_auth";

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String HEAD_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private JobResult getResult() throws Exception {

        return updateService.requestUpdatedDocuments(
                "NhuPhuc205",
                "TodoAppCloud",
                "eval-v2/D01-token-expiry",
                HEAD_SHA,
                List.of("server/routes/auth.js"),
                DOC_ID
        );
    }

    private void update(JobResult result)
            throws Exception {

        ingestionService.updateDocument(
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                DOC_ID,
                result
        );
    }

    private int count(String sql) {

        return jdbcTemplate.queryForObject(
                sql, Integer.class, PROJECT_ID
        );
    }

    @Test
    void shouldUpdateDocumentMarkdown()
            throws Exception {

        update(getResult());

        String markdown = jdbcTemplate.queryForObject(
                """
                SELECT markdown
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                String.class,
                PROJECT_ID,
                DOC_ID
        );

        assertNotNull(markdown);
        assertTrue(markdown.contains("1d"));
        assertFalse(markdown.contains("7d"));
    }

    @Test
    void shouldUpdateDocumentSpecs()
            throws Exception {

        update(getResult());

        List<String> specs = jdbcTemplate.queryForList(
                """
                SELECT s.spec_value
                FROM doc_specs s
                JOIN documents d
                  ON d.id = s.document_id
                WHERE d.project_id = ?
                  AND d.doc_id = ?
                """,
                String.class,
                PROJECT_ID,
                DOC_ID
        );

        assertEquals(5, specs.size());

        assertTrue(specs.stream().anyMatch(
                s -> s.contains("1d")
                        || s.contains("1 ng\u00e0y")
        ));
    }

    @Test
    void shouldPreserveOtherDocuments()
            throws Exception {

        String sql = """
            SELECT doc_id, title, path, markdown,
                   mermaid_diagram, source_node_ids,
                   is_stale, stale_reason
            FROM documents
            WHERE project_id = ?
              AND doc_id <> ?
            ORDER BY id
            """;

        var before = jdbcTemplate.queryForList(
                sql, PROJECT_ID, DOC_ID
        );

        update(getResult());

        var after = jdbcTemplate.queryForList(
                sql, PROJECT_ID, DOC_ID
        );

        assertEquals(before, after);
    }

    @Test
    void shouldPreserveCodeMapAndNodeCalls()
            throws Exception {

        String nodesSql = """
            SELECT COUNT(*)
            FROM code_map_nodes
            WHERE project_id = ?
            """;

        String callsSql = """
            SELECT COUNT(*)
            FROM node_calls
            WHERE project_id = ?
            """;

        int nodesBefore = count(nodesSql);
        int callsBefore = count(callsSql);

        update(getResult());

        assertEquals(nodesBefore, count(nodesSql));
        assertEquals(callsBefore, count(callsSql));
    }

    @Test
    void shouldPreserveSourceNodeMappings()
            throws Exception {

        update(getResult());

        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT JSON_LENGTH(source_node_ids)
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                Integer.class,
                PROJECT_ID,
                DOC_ID
        );

        assertEquals(6, count);
    }

    @Test
    void shouldNotAdvanceProjectCommit()
            throws Exception {

        update(getResult());

        String currentSha = jdbcTemplate.queryForObject(
                """
                SELECT latest_commit_sha
                FROM projects
                WHERE id = ?
                """,
                String.class,
                PROJECT_ID
        );

        assertEquals(BASE_SHA, currentSha);
    }

    @Test
    void shouldRejectWrongBaseCommit()
            throws Exception {

        JobResult result = getResult();

        assertThrows(
                IllegalStateException.class,
                () -> ingestionService.updateDocument(
                        PROJECT_ID,
                        "0000000000000000000000000000000000000000",
                        HEAD_SHA,
                        DOC_ID,
                        result
                )
        );
    }

    @Test
    void shouldRejectWrongHeadCommit()
            throws Exception {

        JobResult result = getResult();

        assertThrows(
                IllegalArgumentException.class,
                () -> ingestionService.updateDocument(
                        PROJECT_ID,
                        BASE_SHA,
                        "0000000000000000000000000000000000000000",
                        DOC_ID,
                        result
                )
        );
    }
    @Test
    void shouldUpdateDocumentSourceCommit()
            throws Exception {

        update(getResult());

        String sourceCommit = jdbcTemplate.queryForObject(
                """
                SELECT source_commit_sha
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                String.class,
                PROJECT_ID,
                DOC_ID
        );

        assertEquals(HEAD_SHA, sourceCommit);
    }
}
