package com.example.docsportal.domain;

import com.example.docsportal.dto.LibraryProjectResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

@Repository
public class ProjectLibraryRepository {

    private final JdbcTemplate jdbcTemplate;

    public ProjectLibraryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<LibraryProjectResponse> findReadyProjects() {
        String sql = """
                SELECT id, name, display_name, repo_url, branch, latest_commit_sha, status, updated_at
                FROM projects
                WHERE LOWER(status) = 'ready'
                ORDER BY id DESC
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> mapRow(rs));
    }

    public List<LibraryProjectResponse> findAllProjects() {
        String sql = """
                SELECT id, name, display_name, repo_url, branch, latest_commit_sha, status, updated_at
                FROM projects
                ORDER BY id DESC
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> mapRow(rs));
    }

    public List<LibraryProjectResponse> findProjectsByStatus(String status) {
        String sql = """
                SELECT id, name, display_name, repo_url, branch, latest_commit_sha, status, updated_at
                FROM projects
                WHERE LOWER(status) = LOWER(?)
                ORDER BY id DESC
                """;
        return jdbcTemplate.query(sql, (rs, rowNum) -> mapRow(rs), status.trim());
    }

    public boolean existsById(Long projectId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM projects WHERE id = ?",
                Integer.class,
                projectId
        );
        return count != null && count > 0;
    }

    public int deleteById(Long projectId) {
        return jdbcTemplate.update("DELETE FROM projects WHERE id = ?", projectId);
    }

    private LibraryProjectResponse mapRow(ResultSet rs) throws SQLException {
        Timestamp ts = rs.getTimestamp("updated_at");
        Instant updatedAt = ts != null ? ts.toInstant() : null;
        return new LibraryProjectResponse(
                rs.getLong("id"),
                rs.getString("name"),
                rs.getString("display_name"),
                rs.getString("repo_url"),
                rs.getString("branch"),
                rs.getString("latest_commit_sha"),
                rs.getString("status"),
                updatedAt
        );
    }
}