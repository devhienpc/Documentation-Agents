package com.example.docsportal.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class ProjectQueryRepository {

    private final JdbcTemplate jdbcTemplate;

    public ProjectQueryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record ProjectRow(
            long id,
            String name,
            String repoUrl,
            String latestCommitSha,
            String lastJobId,
            String status,
            Instant lastAnalyzedAt
    ) {}

    public record DocSummaryRow(
            long id,
            String docId,
            String title,
            String path
    ) {}

    public List<ProjectRow> findAllProjects() {
        String sql = """
            SELECT id, name, repo_url, latest_commit_sha, last_job_id, status, last_analyzed_at
            FROM projects
            ORDER BY id ASC
            """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ProjectRow(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("repo_url"),
                        rs.getString("latest_commit_sha"),
                        rs.getString("last_job_id"),
                        rs.getString("status"),
                        rs.getTimestamp("last_analyzed_at") == null
                                ? null
                                : rs.getTimestamp("last_analyzed_at").toInstant()
                )
        );
    }

    public List<DocSummaryRow> findDocsByProjectId(long projectId) {
        String sql = """
            SELECT id, doc_id, title, path
            FROM documents
            WHERE project_id = ?
            ORDER BY path ASC, id ASC
            """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new DocSummaryRow(
                        rs.getLong("id"),
                        rs.getString("doc_id"),
                        rs.getString("title"),
                        rs.getString("path")
                ),
                projectId
        );
    }
    public record DocDetailRow(
            long id,
            long projectId,
            String docId,
            String title,
            String path,
            String markdown,
            String mermaidDiagram,
            String sourceNodeIdsJson
    ) {}

    public record DocSpecRow(
            long id,
            String specKey,
            String specValue
    ) {}

    public Optional<DocDetailRow> findDocById(long docId) {
        String sql = """
        SELECT id, project_id, doc_id, title, path, markdown, mermaid_diagram, source_node_ids
        FROM documents
        WHERE id = ?
        LIMIT 1
        """;
        var rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new DocDetailRow(
                        rs.getLong("id"),
                        rs.getLong("project_id"),
                        rs.getString("doc_id"),
                        rs.getString("title"),
                        rs.getString("path"),
                        rs.getString("markdown"),
                        rs.getString("mermaid_diagram"),
                        rs.getString("source_node_ids")
                ),
                docId
        );
        return rows.stream().findFirst();
    }

    public List<DocSpecRow> findSpecsByDocumentId(long documentId) {
        String sql = """
        SELECT id, spec_key, spec_value
        FROM doc_specs
        WHERE document_id = ?
        ORDER BY id ASC
        """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new DocSpecRow(
                        rs.getLong("id"),
                        rs.getString("spec_key"),
                        rs.getString("spec_value")
                ),
                documentId
        );
    }
    public record NodeCallRow(
            long id,
            long projectId,
            Long callerPk,
            String callerNodeId,
            String calleeNodeId,
            Long calleePk,
            String analysisStatus
    ) {}

    public List<NodeCallRow> findCallsByNodeId(String nodeId, Long projectId) {
        if (projectId != null) {
            String sql = """
            SELECT id, project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status
            FROM node_calls
            WHERE project_id = ?
              AND (caller_node_id = ? OR callee_node_id = ?)
            ORDER BY id ASC
            """;
            return jdbcTemplate.query(
                    sql,
                    (rs, rowNum) -> mapNodeCallRow(rs),
                    projectId,
                    nodeId,
                    nodeId
            );
        }

        String sql = """
        SELECT id, project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status
        FROM node_calls
        WHERE caller_node_id = ? OR callee_node_id = ?
        ORDER BY id ASC
        """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> mapNodeCallRow(rs),
                nodeId,
                nodeId
        );
    }

    private NodeCallRow mapNodeCallRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        long callerPkVal = rs.getLong("caller_pk");
        Long callerPk = rs.wasNull() ? null : callerPkVal;

        long calleePkVal = rs.getLong("callee_pk");
        Long calleePk = rs.wasNull() ? null : calleePkVal;

        return new NodeCallRow(
                rs.getLong("id"),
                rs.getLong("project_id"),
                callerPk,
                rs.getString("caller_node_id"),
                rs.getString("callee_node_id"),
                calleePk,
                rs.getString("analysis_status")
        );
    }

    public String findLatestCommitShaByProjectId(long projectId) {
        String sql = "SELECT latest_commit_sha FROM projects WHERE id = ?";
        List<String> rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("latest_commit_sha"),
                projectId
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Optional<ProjectRow> findProjectById(long projectId) {
        String sql = """
            SELECT id, name, repo_url,
                   latest_commit_sha, last_job_id, status, last_analyzed_at
            FROM projects
            WHERE id = ?
            LIMIT 1
            """;

        var rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ProjectRow(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("repo_url"),
                        rs.getString("latest_commit_sha"),
                        rs.getString("last_job_id"),
                        rs.getString("status"),
                        rs.getTimestamp("last_analyzed_at") == null
                                ? null
                                : rs.getTimestamp("last_analyzed_at").toInstant()
                ),
                projectId
        );

        return rows.stream().findFirst();
    }

    /**
     * Tìm dự án mới nhất đã có tài liệu trong DB để trang Tài liệu tự động nạp lại khi chuyển tab hoặc tải lại trang.
     */
    public Optional<ProjectRow> findLatestProjectWithDocs() {
        String sql = """
            SELECT p.id, p.name, p.repo_url,
                   p.latest_commit_sha, p.last_job_id, p.status, p.last_analyzed_at
            FROM projects p
            WHERE EXISTS (SELECT 1 FROM documents d WHERE d.project_id = p.id)
            ORDER BY p.updated_at DESC, p.id DESC
            LIMIT 1
            """;
        var rows = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ProjectRow(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("repo_url"),
                        rs.getString("latest_commit_sha"),
                        rs.getString("last_job_id"),
                        rs.getString("status"),
                        rs.getTimestamp("last_analyzed_at") == null
                                ? null
                                : rs.getTimestamp("last_analyzed_at").toInstant()
                )
        );
        if (!rows.isEmpty()) {
            return Optional.of(rows.get(0));
        }

        String fallbackSql = """
            SELECT id, name, repo_url,
                   latest_commit_sha, last_job_id, status, last_analyzed_at
            FROM projects
            ORDER BY updated_at DESC, id DESC
            LIMIT 1
            """;
        var fallbackRows = jdbcTemplate.query(
                fallbackSql,
                (rs, rowNum) -> new ProjectRow(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("repo_url"),
                        rs.getString("latest_commit_sha"),
                        rs.getString("last_job_id"),
                        rs.getString("status"),
                        rs.getTimestamp("last_analyzed_at") == null
                                ? null
                                : rs.getTimestamp("last_analyzed_at").toInstant()
                )
        );
        return fallbackRows.stream().findFirst();
    }
}