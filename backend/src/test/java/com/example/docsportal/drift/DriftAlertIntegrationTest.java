package com.example.docsportal.drift;

import com.example.docsportal.dto.DriftClassificationResult;

import org.junit.jupiter.api.BeforeEach;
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
class DriftAlertIntegrationTest {

    @Autowired
    private DriftAlertService service;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final long PROJECT_ID = 1L;

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String HEAD_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String DOC_ID =
            "doc_module_feature_auth";

    private static final String REASON =
            "Thay đổi thời hạn token từ 7 ngày thành 1 ngày";

    @BeforeEach
    void checkInitialData() {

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

        assertEquals(0, countAlerts());
        assertEquals(0, getStaleStatus());
    }

    private void saveResult(
            String status,
            List<String> docIds,
            String reason
    ) {

        service.saveClassification(
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                List.of(DOC_ID),
                new DriftClassificationResult(
                        status,
                        docIds,
                        reason
                )
        );
    }

    private int countAlerts() {

        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM drift_alerts
                WHERE project_id = ?
                  AND base_commit_sha = ?
                  AND head_commit_sha = ?
                  AND doc_id = ?
                """,
                Integer.class,
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                DOC_ID
        );
    }

    private int getStaleStatus() {

        return jdbcTemplate.queryForObject(
                """
                SELECT is_stale
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                Integer.class,
                PROJECT_ID,
                DOC_ID
        );
    }

    private String getStaleReason() {

        return jdbcTemplate.queryForObject(
                """
                SELECT stale_reason
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                String.class,
                PROJECT_ID,
                DOC_ID
        );
    }

    @Test
    void majorDrift_shouldInsertAlert() {

        saveResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        assertEquals(1, countAlerts());

        String severity = jdbcTemplate.queryForObject(
                """
                SELECT severity
                FROM drift_alerts
                WHERE project_id = ?
                  AND base_commit_sha = ?
                  AND head_commit_sha = ?
                  AND doc_id = ?
                """,
                String.class,
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                DOC_ID
        );

        assertEquals("MAJOR_DRIFT", severity);
    }

    @Test
    void majorDrift_shouldMarkDocumentStale() {

        saveResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        assertEquals(1, getStaleStatus());
    }

    @Test
    void majorDrift_shouldSaveStaleReason() {

        saveResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        assertEquals(REASON, getStaleReason());
    }

    @Test
    void minorDrift_shouldNotMarkStale() {

        saveResult(
                "minor",
                List.of(DOC_ID),
                "Thay đổi tên biến"
        );

        assertEquals(1, countAlerts());
        assertEquals(0, getStaleStatus());
    }

    @Test
    void noChange_shouldNotInsertAlert() {

        saveResult(
                "no_change",
                List.of(),
                "Không ảnh hưởng tài liệu"
        );

        assertEquals(0, countAlerts());
        assertEquals(0, getStaleStatus());
    }

    @Test
    void repeatedResult_shouldNotDuplicateAlert() {

        saveResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        saveResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        assertEquals(1, countAlerts());
        assertEquals(1, getStaleStatus());
    }

    @Test
    void invalidDocument_shouldNotInsertAlert() {

        assertThrows(
                IllegalArgumentException.class,
                () -> saveResult(
                        "major_drift",
                        List.of("fake_doc"),
                        REASON
                )
        );

        assertEquals(0, countAlerts());
        assertEquals(0, getStaleStatus());
    }

    @Test
    void noChange_shouldNotClearExistingStale() {

        saveResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        saveResult(
                "no_change",
                List.of(),
                "Không ảnh hưởng tài liệu"
        );

        assertEquals(1, countAlerts());
        assertEquals(1, getStaleStatus());
        assertEquals(REASON, getStaleReason());
    }
}