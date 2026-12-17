
package com.example.docsportal.drift;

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
        "spring.jpa.hibernate.ddl-auto=none"
})
@Transactional
class DriftSourceSnapshotIntegrationTest {

    private static final long PROJECT_ID = 1L;

    private static final String BASE =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String HEAD =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String AUTH_FILE =
            "server/routes/auth.js";

    @Autowired
    private DriftSourceSyncService sourceService;

    @Autowired
    private DriftSnapshotService snapshotService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DriftUpdateService updateService;

    @Test
    void shouldSyncD01SourceAndPreserveBase() {

        int total = sourceService.syncSource(
                PROJECT_ID,
                "NhuPhuc205",
                "TodoAppCloud",
                HEAD,
                List.of(AUTH_FILE)
        );

        assertEquals(61, total);

        String oldContent = getSource(BASE);
        String newContent = getSource(HEAD);

        assertTrue(oldContent.contains("7d"));
        assertTrue(newContent.contains("1d"));

        assertFalse(newContent.contains("7d"));

        assertEquals(
                oldContent.replace("7d", "1d"),
                newContent
        );

        assertEquals(61, count(
                "source_files", BASE
        ));

        assertEquals(61, count(
                "source_files", HEAD
        ));

        System.out.println(
                "PASS: 61 files, old 7d, new 1d"
        );
    }

    @Test
    void shouldCopyD01Snapshot() {

        var result =
                snapshotService.copyUnchangedStructure(
                        PROJECT_ID, BASE, HEAD
                );

        assertEquals(188, result.totalNodes());
        assertEquals(299, result.totalMappings());

        assertEquals(188, count(
                "code_map_node_snapshots", BASE
        ));

        assertEquals(188, count(
                "code_map_node_snapshots", HEAD
        ));

        assertEquals(299, count(
                "doc_source_nodes", BASE
        ));

        assertEquals(299, count(
                "doc_source_nodes", HEAD
        ));

        assertEquals(20, countProject("documents"));
        assertEquals(279, countProject("node_calls"));

        System.out.println(
                "PASS: 188 nodes, 299 mappings, "
                        + "20 documents, 279 calls"
        );
    }

    @Test
    void shouldRejectInvalidHeadSha() {

        assertThrows(
                IllegalArgumentException.class,
                () -> sourceService.syncSource(
                        PROJECT_ID,
                        "NhuPhuc205",
                        "TodoAppCloud",
                        "invalid-sha",
                        List.of(AUTH_FILE)
                )
        );
    }

    @Test
    void shouldRejectEmptyChangedFiles() {

        assertThrows(
                IllegalArgumentException.class,
                () -> sourceService.syncSource(
                        PROJECT_ID,
                        "NhuPhuc205",
                        "TodoAppCloud",
                        HEAD,
                        List.of()
                )
        );
    }

    @Test
    void shouldRejectWrongBaseCommit() {

        assertThrows(
                IllegalStateException.class,
                () -> snapshotService.copyUnchangedStructure(
                        PROJECT_ID,
                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                        HEAD
                )
        );
    }

    @Test
    void shouldRejectSameCommit() {

        assertThrows(
                IllegalArgumentException.class,
                () -> snapshotService.copyUnchangedStructure(
                        PROJECT_ID, BASE, BASE
                )
        );
    }

    private String getSource(String sha) {

        return jdbcTemplate.queryForObject(
                """
                SELECT content
                FROM source_files
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND file_path = ?
                """,
                String.class,
                PROJECT_ID,
                sha,
                AUTH_FILE
        );
    }

    private int count(String table, String sha) {

        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table
                        + " WHERE project_id = ? AND commit_sha = ?",
                Integer.class,
                PROJECT_ID,
                sha
        );
    }

    private int countProject(String table) {

        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + table
                        + " WHERE project_id = ?",
                Integer.class,
                PROJECT_ID
        );
    }
    @Test
    void shouldValidateD01UnchangedStructure() throws Exception {

        var result = updateService.requestUpdatedDocuments(
                "NhuPhuc205",
                "TodoAppCloud",
                "eval-v2/D01-token-expiry",
                HEAD,
                List.of(AUTH_FILE),
                "doc_module_feature_auth"
        );

        assertDoesNotThrow(() ->
                snapshotService.validateUnchangedStructure(
                        PROJECT_ID,
                        BASE,
                        "doc_module_feature_auth",
                        List.of(AUTH_FILE),
                        result
                )
        );
    }
}
