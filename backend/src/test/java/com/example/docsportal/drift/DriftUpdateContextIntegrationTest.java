
package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftAlertRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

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
class DriftUpdateContextIntegrationTest {

    @Autowired
    private DriftAlertRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final long PROJECT_ID = 1L;

    private static final String DOC_ID =
            "doc_module_feature_auth";

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String HEAD_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String ALERT_CODE =
            "TEST_D01_UPDATE_CONTEXT";

    private void createAlert() {
        repository.upsertAlert(
                PROJECT_ID,
                ALERT_CODE,
                "MAJOR_DRIFT",
                DOC_ID,
                BASE_SHA,
                HEAD_SHA,
                "Token expiry changed from 7d to 1d"
        );
    }

    private void saveContext(String headSha) {
        repository.saveUpdateContext(
                PROJECT_ID,
                BASE_SHA,
                headSha,
                "NhuPhuc205",
                "TodoAppCloud",
                "eval-v2/D01-token-expiry",
                "[\"server/routes/auth.js\"]"
        );
    }

    private Map<String, Object> readContext() {
        return jdbcTemplate.queryForMap("""
            SELECT source_owner,
                   source_repo,
                   source_branch,
                   changed_files,
                   status
            FROM drift_alerts
            WHERE project_id = ?
              AND alert_code = ?
            """,
                PROJECT_ID,
                ALERT_CODE
        );
    }

    @Test
    void shouldSaveRepositoryContext() {
        createAlert();
        saveContext(HEAD_SHA);

        var row = readContext();

        assertEquals(
                "NhuPhuc205",
                row.get("source_owner")
        );

        assertEquals(
                "TodoAppCloud",
                row.get("source_repo")
        );

        assertEquals(
                "eval-v2/D01-token-expiry",
                row.get("source_branch")
        );
    }

    @Test
    void shouldSaveChangedFiles() {
        createAlert();
        saveContext(HEAD_SHA);

        var row = readContext();

        assertNotNull(row.get("changed_files"));

        assertTrue(
                row.get("changed_files")
                        .toString()
                        .contains("server/routes/auth.js")
        );
    }

    @Test
    void shouldNotUpdateDifferentCommit() {
        createAlert();

        saveContext(
                "0000000000000000000000000000000000000000"
        );

        var row = readContext();

        assertNull(row.get("source_owner"));
        assertNull(row.get("changed_files"));
    }

    @Test
    void shouldNotUpdateClosedAlert() {
        createAlert();

        jdbcTemplate.update("""
            UPDATE drift_alerts
            SET status = 'CLOSED'
            WHERE project_id = ?
              AND alert_code = ?
            """,
                PROJECT_ID,
                ALERT_CODE
        );

        saveContext(HEAD_SHA);

        var row = readContext();

        assertEquals("CLOSED", row.get("status"));
        assertNull(row.get("source_owner"));
        assertNull(row.get("changed_files"));
    }
}
