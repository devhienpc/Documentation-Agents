package com.example.docsportal.domain;

import com.example.docsportal.dto.DriftAlertDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
public class DriftAlertRepository {

    private final JdbcTemplate jdbcTemplate;

    public DriftAlertRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private static final RowMapper<DriftAlertDto> ROW_MAPPER = (rs, rowNum) -> {
        Timestamp createdTs = rs.getTimestamp("created_at");
        Timestamp updatedTs = rs.getTimestamp("updated_at");
        Instant createdAt = createdTs != null ? createdTs.toInstant() : null;
        Instant updatedAt = updatedTs != null ? updatedTs.toInstant() : null;

        return new DriftAlertDto(
                rs.getLong("id"),
                rs.getLong("project_id"),
                rs.getString("alert_code"),
                rs.getString("severity"),
                rs.getString("status"),
                rs.getString("doc_id"),
                rs.getString("doc_path"),
                rs.getString("node_id"),
                rs.getString("file_path"),
                rs.getString("base_commit_sha"),
                rs.getString("head_commit_sha"),
                rs.getString("title"),
                rs.getString("reason"),
                createdAt,
                updatedAt,
                rs.getString("update_job_id"),
                rs.getString("update_error_code"),
                rs.getString("update_error_message")
        );
    };

    public List<DriftAlertDto> findByProjectId(Long projectId, String status) {
        String baseSelect = """
                SELECT a.id, a.project_id, a.alert_code, a.severity, a.status,
                       a.doc_id, a.doc_path, a.node_id, a.file_path,
                       a.base_commit_sha, a.head_commit_sha, a.title, a.reason,
                       a.created_at, a.updated_at, a.update_job_id,
                       CASE
                           WHEN UPPER(a.status) = 'OPEN' AND UPPER(a.severity) = 'MAJOR_DRIFT' THEN (
                               SELECT j.error_code
                               FROM analysis_jobs j
                               WHERE j.project_id = a.project_id
                                 AND j.commit_sha = a.head_commit_sha
                                 AND j.status = 'failed'
                               ORDER BY j.id DESC
                               LIMIT 1
                           )
                           ELSE NULL
                       END AS update_error_code,
                       CASE
                           WHEN UPPER(a.status) = 'OPEN' AND UPPER(a.severity) = 'MAJOR_DRIFT' THEN (
                               SELECT j.error_message
                               FROM analysis_jobs j
                               WHERE j.project_id = a.project_id
                                 AND j.commit_sha = a.head_commit_sha
                                 AND j.status = 'failed'
                               ORDER BY j.id DESC
                               LIMIT 1
                           )
                           ELSE NULL
                       END AS update_error_message
                FROM drift_alerts a
                """;

        if (status != null && !status.isBlank()) {
            String sql = baseSelect + """
                    WHERE a.project_id = ? AND UPPER(a.status) = UPPER(?)
                    ORDER BY CASE WHEN UPPER(a.severity) = 'MAJOR_DRIFT' THEN 0 ELSE 1 END, a.id DESC
                    """;
            return jdbcTemplate.query(sql, ROW_MAPPER, projectId, status.trim());
        }

        String sql = baseSelect + """
                WHERE a.project_id = ?
                ORDER BY CASE WHEN UPPER(a.severity) = 'MAJOR_DRIFT' THEN 0 ELSE 1 END, a.id DESC
                """;
        return jdbcTemplate.query(sql, ROW_MAPPER, projectId);
    }
    public boolean lockProjectAtBase(
            long projectId,
            String baseSha
    ) {
        List<String> commits = jdbcTemplate.query(
                """
                SELECT latest_commit_sha
                FROM projects
                WHERE id = ?
                FOR UPDATE
                """,
                (rs, rowNum) -> rs.getString("latest_commit_sha"),
                projectId
        );

        return !commits.isEmpty()
                && baseSha.equalsIgnoreCase(commits.get(0));
    }

    public boolean documentExists(
            long projectId,
            String docId
    ) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM documents
                WHERE project_id = ? AND doc_id = ?
                """,
                Integer.class,
                projectId,
                docId
        );

        return count != null && count > 0;
    }

    public void upsertAlert(
            long projectId,
            String alertCode,
            String severity,
            String docId,
            String baseSha,
            String headSha,
            String reason
    ) {
        String sql = """
        INSERT INTO drift_alerts (
            project_id,
            alert_code,
            severity,
            status,
            doc_id,
            doc_path,
            base_commit_sha,
            head_commit_sha,
            title,
            reason
        )
        SELECT
            d.project_id,
            ?,
            ?,
            'OPEN',
            d.doc_id,
            LEFT(d.path, 255),
            ?,
            ?,
            LEFT(d.title, 255),
            ?
        FROM documents d
        WHERE d.project_id = ?
          AND d.doc_id = ?
        ON DUPLICATE KEY UPDATE
            severity = CASE
                WHEN severity = 'MAJOR_DRIFT'
                    THEN severity
                ELSE VALUES(severity)
            END,
            reason = VALUES(reason),
            updated_at = CURRENT_TIMESTAMP
        """;

        jdbcTemplate.update(
                sql,
                alertCode,
                severity,
                baseSha,
                headSha,
                reason,
                projectId,
                docId
        );
    }

    public void markDocumentStale(
            long projectId,
            String docId,
            String reason
    ) {
        String sql = """
        UPDATE documents
        SET is_stale = 1,
            stale_reason = ?
        WHERE project_id = ?
          AND doc_id = ?
        """;

        jdbcTemplate.update(
                sql,
                reason,
                projectId,
                docId
        );
        jdbcTemplate.update("UPDATE projects SET is_stale = 1 WHERE id = ?", projectId);
    }


    public int supersedeOpenMinorAlertsForDoc(
            long projectId,
            String docId,
            String keepAlertCode
    ) {
        String sql = """
        UPDATE drift_alerts
        SET status = 'DISMISSED',
            updated_at = CURRENT_TIMESTAMP
        WHERE project_id = ?
          AND doc_id = ?
          AND status = 'OPEN'
          AND UPPER(severity) <> 'MAJOR_DRIFT'
          AND alert_code <> ?
        """;
        return jdbcTemplate.update(sql, projectId, docId, keepAlertCode);
    }

    public int dismissMinorAlert(long projectId, long alertId) {
        String sql = """
        UPDATE drift_alerts
        SET status = 'DISMISSED',
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
          AND project_id = ?
          AND status = 'OPEN'
          AND UPPER(severity) <> 'MAJOR_DRIFT'
        """;
        return jdbcTemplate.update(sql, alertId, projectId);
    }

    public int dismissAllOpenMinorAlerts(long projectId) {
        String sql = """
        UPDATE drift_alerts
        SET status = 'DISMISSED',
            updated_at = CURRENT_TIMESTAMP
        WHERE project_id = ?
          AND status = 'OPEN'
          AND UPPER(severity) <> 'MAJOR_DRIFT'
        """;
        return jdbcTemplate.update(sql, projectId);
    }

    public void saveUpdateContext(
            long projectId,
            String baseSha,
            String headSha,
            String owner,
            String repo,
            String branch,
            String changedFilesJson
    ) {
        String sql = """
        UPDATE drift_alerts
        SET source_owner = ?,
            source_repo = ?,
            source_branch = ?,
            changed_files = CAST(? AS JSON),
            updated_at = CURRENT_TIMESTAMP
        WHERE project_id = ?
          AND base_commit_sha = ?
          AND head_commit_sha = ?
          AND status = 'OPEN'
        """;

        jdbcTemplate.update(
                sql,
                owner,
                repo,
                branch,
                changedFilesJson,
                projectId,
                baseSha,
                headSha
        );
    }
}