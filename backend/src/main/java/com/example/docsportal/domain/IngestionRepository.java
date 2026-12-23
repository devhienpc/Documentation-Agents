package com.example.docsportal.domain;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

// Lớp truy cập dữ liệu SQL bằng JdbcTemplate cho luồng project và ingestion.
@Repository
public class IngestionRepository {

    private final JdbcTemplate jdbcTemplate;

    public IngestionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    // Tìm id project theo repo_url, không có thì trả về null.
    public Long findProjectIdByRepoUrl(String repoUrl) {
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT id FROM projects WHERE repo_url = ?", Long.class, repoUrl);
        } catch (EmptyResultDataAccessException ex) {
            return null;
        }
    }

    // Tạo mới bản ghi project với trạng thái ban đầu là analyzing.
    public void insertProject(String repoUrl, String name) {
        String sql = """
                INSERT INTO projects (repo_url, name, status)
                VALUES (?, ?, 'analyzing')
                """;
        jdbcTemplate.update(sql, repoUrl, name);
    }

    // Cập nhật trạng thái project (analyzing, ready, failed).
    public void updateProjectStatus(Long projectId, ProjectStatus status) {
        String sql = """
            UPDATE projects
            SET status = ?,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = ?
            """;
        jdbcTemplate.update(sql, status.value(), projectId);
    }

    public Long findProjectIdByRepoUrlAndBranch(String repoUrl, String branch) {
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT id FROM projects WHERE repo_url = ? AND branch = ?",
                    Long.class,
                    repoUrl,
                    branch
            );
        } catch (EmptyResultDataAccessException ex) {
            return null;
        }
    }

    public void insertProject(String repoUrl, String name, String branch, Long createdBy) {
        String sql = """
            INSERT INTO projects (repo_url, name, display_name, branch, status, created_by)
            VALUES (?, ?, ?, ?, ?, ?)
            """;
        jdbcTemplate.update(sql, repoUrl, name, name, branch, ProjectStatus.ANALYZING.value(), createdBy);
    }

    public void updateProjectDisplayName(Long projectId, String displayName) {
        String sql = """
            UPDATE projects
            SET display_name = ?,
                updated_at = CURRENT_TIMESTAMP
            WHERE id = ?
            """;
        jdbcTemplate.update(sql, displayName, projectId);
    }

    // Thêm mới hoặc cập nhật thông tin job phân tích.
    public void upsertAnalysisJob(Long projectId, String jobId, String commitSha, String status) {
        String sql = """
                INSERT INTO analysis_jobs (project_id, job_id, commit_sha, status, job_kind)
                VALUES (?, ?, ?, ?, 'full')
                ON DUPLICATE KEY UPDATE
                    commit_sha = COALESCE(VALUES(commit_sha), commit_sha),
                    status = VALUES(status),
                    job_kind = 'full',
                    error_code = NULL,
                    error_message = NULL,
                    updated_at = CURRENT_TIMESTAMP
                """;
        jdbcTemplate.update(sql, projectId, jobId, commitSha, status);
    }

    public void saveAnalysisResult(Long projectId, String jobId, String commitSha, String rawResult) {
        jdbcTemplate.update("""
                INSERT INTO analysis_jobs (project_id, job_id, commit_sha, status, job_kind, raw_result)
                VALUES (?, ?, ?, 'processing', 'full', ?)
                ON DUPLICATE KEY UPDATE
                    commit_sha = VALUES(commit_sha), status = 'processing', job_kind = 'full',
                    raw_result = VALUES(raw_result), error_code = NULL, error_message = NULL,
                    updated_at = CURRENT_TIMESTAMP
                """, projectId, jobId, commitSha, rawResult);
    }

    public void recordFailedAnalysisJob(Long projectId, String jobId, String commitSha,
                                        String errorCode, String errorMessage) {
        String code = errorCode != null && errorCode.length() > 64 ? errorCode.substring(0, 64) : errorCode;
        jdbcTemplate.update("""
                INSERT INTO analysis_jobs (project_id, job_id, commit_sha, status, job_kind, error_code, error_message)
                VALUES (?, ?, ?, 'failed', 'full', ?, ?)
                ON DUPLICATE KEY UPDATE
                    commit_sha = COALESCE(VALUES(commit_sha), commit_sha), status = 'failed', job_kind = 'full',
                    error_code = VALUES(error_code), error_message = VALUES(error_message), updated_at = CURRENT_TIMESTAMP
                """, projectId, jobId, commitSha, code, errorMessage);
    }

    public record StoredJob(Long projectId, String jobId, String commitSha, String kind,
                            String status, String errorCode, String errorMessage, String rawResult) {}

    public Optional<StoredJob> findStoredJob(Long projectId, String jobId) {
        return jdbcTemplate.query("""
                SELECT project_id, job_id, commit_sha, job_kind, status, error_code, error_message, raw_result
                FROM analysis_jobs WHERE project_id = ? AND job_id = ?
                """, (rs, rowNum) -> new StoredJob(rs.getLong("project_id"), rs.getString("job_id"),
                rs.getString("commit_sha"), rs.getString("job_kind"), rs.getString("status"),
                rs.getString("error_code"), rs.getString("error_message"), rs.getString("raw_result")),
                projectId, jobId).stream().findFirst();
    }

    public List<String> findDocumentIds(Long projectId) {
        return jdbcTemplate.queryForList("SELECT doc_id FROM documents WHERE project_id = ?", String.class, projectId);
    }

    public List<String> findNodeIds(Long projectId) {
        return jdbcTemplate.queryForList("SELECT node_id FROM code_map_nodes WHERE project_id = ?", String.class, projectId);
    }

    public int countSourceFiles(Long projectId, String commitSha) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM source_files WHERE project_id = ? AND commit_sha = ?",
                Integer.class, projectId, commitSha);
        return count == null ? 0 : count;
    }

    // Cập nhật commit mới nhất, job mới nhất, thời điểm phân tích và trạng thái ready cho project.
    public void updateProjectAfterIngest(Long projectId, String commitSha, String jobId) {
        String sql = """
                UPDATE projects
                SET latest_commit_sha = COALESCE(?, latest_commit_sha),
                    current_commit_sha = COALESCE(?, current_commit_sha),
                    last_job_id = COALESCE(?, last_job_id),
                    last_analyzed_at = CURRENT_TIMESTAMP,
                    status = ?,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """;
        jdbcTemplate.update(sql, commitSha, commitSha, jobId, ProjectStatus.READY.value(), projectId);
    }

    // Thêm mới hoặc cập nhật một node trong bảng code_map_nodes.
    public void upsertCodeMapNode(
            Long projectId,
            String nodeId,
            String name,
            String filePath,
            int startLine,
            int endLine
    ) {
        String sql = """
                INSERT INTO code_map_nodes (project_id, node_id, name, file_path, start_line, end_line)
                VALUES (?, ?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    name = VALUES(name),
                    file_path = VALUES(file_path),
                    start_line = VALUES(start_line),
                    end_line = VALUES(end_line)
                """;
        jdbcTemplate.update(sql, projectId, nodeId, name, filePath, startLine, endLine);
    }

    // Lấy primary key (id) của một node theo project_id và node_id.
    public Long findCodeMapNodeId(Long projectId, String nodeId) {
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT id FROM code_map_nodes WHERE project_id = ? AND node_id = ?",
                    Long.class,
                    projectId,
                    nodeId
            );
        } catch (EmptyResultDataAccessException ex) {
            return null;
        }
    }

    // Xóa toàn bộ node_calls cũ của project trước khi nạp lại.
    public void deleteNodeCallsByProjectId(Long projectId) {
        jdbcTemplate.update("DELETE FROM node_calls WHERE project_id = ?", projectId);
    }

    // Thêm mới hoặc cập nhật một tài liệu trong bảng documents.
    public void upsertDocument(
            Long projectId,
            String docId,
            String title,
            String path,
            String markdown,
            String mermaidDiagram,
            String sourceNodeIdsJson
    ) {
        String sql = """
                INSERT INTO documents (project_id, doc_id, title, path, markdown, mermaid_diagram, source_node_ids)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS JSON))
                ON DUPLICATE KEY UPDATE
                    title = VALUES(title),
                    path = VALUES(path),
                    markdown = VALUES(markdown),
                    mermaid_diagram = VALUES(mermaid_diagram),
                    source_node_ids = VALUES(source_node_ids)
                """;
        jdbcTemplate.update(
                sql,
                projectId,
                docId,
                title,
                path,
                markdown,
                mermaidDiagram,
                sourceNodeIdsJson
        );
    }

    // Lấy primary key (id) của document theo project_id và doc_id.
    public Long findDocumentId(Long projectId, String docId) {
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT id FROM documents WHERE project_id = ? AND doc_id = ?",
                    Long.class,
                    projectId,
                    docId
            );
        } catch (EmptyResultDataAccessException ex) {
            return null;
        }
    }

    // Xóa toàn bộ spec cũ của một document trước khi ghi lại.
    public void deleteSpecsByDocumentId(Long documentId) {
        jdbcTemplate.update("DELETE FROM doc_specs WHERE document_id = ?", documentId);
    }

    // Thêm một dòng spec vào bảng doc_specs.
    public void insertDocSpec(Long documentId, String specKey, String specValue) {
        String sql = "INSERT INTO doc_specs (document_id, spec_key, spec_value) VALUES (?, ?, ?)";
        jdbcTemplate.update(sql, documentId, specKey, specValue);
    }

    public void deleteDriftSnapshots(Long projectId, String commitSha) {
        jdbcTemplate.update(
                "DELETE FROM doc_source_nodes WHERE project_id = ? AND commit_sha = ?",
                projectId, commitSha
        );

        jdbcTemplate.update(
                "DELETE FROM code_map_node_snapshots WHERE project_id = ? AND commit_sha = ?",
                projectId, commitSha
        );
    }

    public void insertCodeMapSnapshot(
            Long projectId,
            String commitSha,
            String nodeId,
            String name,
            String filePath,
            int startLine,
            int endLine
    ) {
        String sql = """
            INSERT INTO code_map_node_snapshots
            (project_id, commit_sha, node_id, name,
             file_path, start_line, end_line)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                name = VALUES(name),
                file_path = VALUES(file_path),
                start_line = VALUES(start_line),
                end_line = VALUES(end_line)
            """;

        jdbcTemplate.update(
                sql, projectId, commitSha, nodeId,
                name, filePath, startLine, endLine
        );
    }

    public void insertDocSourceNode(
            Long projectId,
            String commitSha,
            String docId,
            String nodeId
    ) {
        String sql = """
            INSERT INTO doc_source_nodes
            (project_id, commit_sha, doc_id, node_id)
            VALUES (?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                node_id = VALUES(node_id)
            """;

        jdbcTemplate.update(
                sql, projectId, commitSha, docId, nodeId
        );
    }

    // Chèn mới hoặc cập nhật node_call khi trùng cặp caller - callee trong cùng project
    public void upsertNodeCall(Long projectId, Long callerPk, String callerNodeId, String calleeNodeId, Long calleePk, String analysisStatus) {
        String sql = "INSERT INTO node_calls (project_id, caller_pk, caller_node_id, callee_node_id, callee_pk, analysis_status) VALUES (?, ?, ?, ?, ?, ?) " +
                "ON DUPLICATE KEY UPDATE caller_pk = VALUES(caller_pk), callee_pk = VALUES(callee_pk), analysis_status = VALUES(analysis_status)";
        jdbcTemplate.update(sql, projectId, callerPk, callerNodeId, calleeNodeId, calleePk, analysisStatus);
    }
    public void markProjectReady(Long projectId) {
        jdbcTemplate.update(
                """
                UPDATE projects
                SET status = 'ready',
                    last_analyzed_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """,
                projectId
        );
    }
}
