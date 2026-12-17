package com.example.docsportal.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class SourceFileRepository {

    private final JdbcTemplate jdbcTemplate;

    public SourceFileRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record StoredSourceFile(String content, int totalLines) {}

    public void upsert(long projectId, String commitSha, String filePath, String content, int totalLines) {
        String sql = """
            INSERT INTO source_files (project_id, commit_sha, file_path, content, total_lines)
            VALUES (?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                content = VALUES(content),
                total_lines = VALUES(total_lines)
            """;
        jdbcTemplate.update(sql, projectId, commitSha, filePath, content, totalLines);
    }

    public Optional<StoredSourceFile> findFileContent(long projectId, String commitSha, String filePath) {
        String sql = """
            SELECT content, total_lines
            FROM source_files
            WHERE project_id = ?
              AND commit_sha = ?
              AND file_path = ?
            LIMIT 1
            """;
        var rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new StoredSourceFile(
                        rs.getString("content"),
                        rs.getInt("total_lines")
                ),
                projectId,
                commitSha,
                filePath
        );
        return rows.stream().findFirst();
    }

    /**
     * Tìm các file trong source_files (đúng commit) có nội dung chứa {@code keyword} (không phân biệt hoa thường).
     */
    public java.util.List<SourceFileHit> searchContent(long projectId, String commitSha, String keyword, int limit) {
        String escaped = keyword.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String sql = """
            SELECT file_path, content, total_lines
            FROM source_files
            WHERE project_id = ?
              AND commit_sha = ?
              AND LOWER(content) LIKE ?
            ORDER BY file_path
            LIMIT ?
            """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new SourceFileHit(rs.getString("file_path"), rs.getString("content"), rs.getInt("total_lines")),
                projectId,
                commitSha,
                "%" + escaped + "%",
                Math.max(1, limit)
        );
    }

    public record SourceFileHit(String filePath, String content, int totalLines) {}

    public Optional<String> findLatestCommitShaByProjectId(long projectId) {
        String sql = """
            SELECT latest_commit_sha
            FROM projects
            WHERE id = ?
            LIMIT 1
            """;
        var rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("latest_commit_sha"),
                projectId
        );
        return rows.stream().findFirst();
    }
}