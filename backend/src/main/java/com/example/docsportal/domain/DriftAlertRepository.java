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
                updatedAt
        );
    };

    public List<DriftAlertDto> findByProjectId(Long projectId, String status) {
        if (status != null && !status.isBlank()) {
            String sql = """
                    SELECT id, project_id, alert_code, severity, status,
                           doc_id, doc_path, node_id, file_path,
                           base_commit_sha, head_commit_sha, title, reason,
                           created_at, updated_at
                    FROM drift_alerts
                    WHERE project_id = ? AND UPPER(status) = UPPER(?)
                    ORDER BY id DESC
                    """;
            return jdbcTemplate.query(sql, ROW_MAPPER, projectId, status.trim());
        }

        String sql = """
                SELECT id, project_id, alert_code, severity, status,
                       doc_id, doc_path, node_id, file_path,
                       base_commit_sha, head_commit_sha, title, reason,
                       created_at, updated_at
                FROM drift_alerts
                WHERE project_id = ?
                ORDER BY id DESC
                """;
        return jdbcTemplate.query(sql, ROW_MAPPER, projectId);
    }
}