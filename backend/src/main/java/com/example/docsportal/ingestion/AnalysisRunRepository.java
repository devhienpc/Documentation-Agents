package com.example.docsportal.ingestion;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
class AnalysisRunRepository {

    record Ticket(long id, long projectId) {}

    record Run(long id, long projectId, String jobId, String status, String stage, int progressPercent,
               String message, long elapsedSeconds, Instant createdAt, Instant updatedAt, String errorCode,
               String errorMessage, String upstreamJobId, String rawResult, String affectedDocIds,
               String repoUrl, String branch) {

        long currentElapsedSeconds() {
            long sinceCreation = Duration.between(createdAt, Instant.now()).toSeconds();
            return isRunning() ? Math.max(elapsedSeconds, sinceCreation) : elapsedSeconds;
        }

        boolean isRunning() {
            return "processing".equals(status) || "queued".equals(status);
        }
    }

    private static final String READ = """
            SELECT j.id, j.project_id, j.job_id, j.status, j.stage, j.progress_percent, j.message,
                   j.elapsed_seconds, j.created_at, j.updated_at, j.error_code, j.error_message, j.upstream_job_id,
                   %s AS raw_result, j.affected_doc_ids, p.repo_url, p.branch
            FROM analysis_jobs j
            JOIN projects p ON p.id = j.project_id
            """;
    private static final String READ_STATUS = READ.formatted("CASE WHEN j.status = 'done' THEN j.raw_result END");
    private static final String READ_FOR_WORKER = READ.formatted("j.raw_result");

    private static final RowMapper<Run> ROW = (rs, index) -> new Run(
            rs.getLong("id"), rs.getLong("project_id"), rs.getString("job_id"),
            rs.getString("status"), rs.getString("stage"), rs.getInt("progress_percent"), rs.getString("message"),
            rs.getLong("elapsed_seconds"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant(), rs.getString("error_code"), rs.getString("error_message"),
            rs.getString("upstream_job_id"), rs.getString("raw_result"), rs.getString("affected_doc_ids"),
            rs.getString("repo_url"), rs.getString("branch"));

    private final JdbcTemplate jdbc;

    AnalysisRunRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    long lockProject(String repoUrl, String branch, String name) {
        jdbc.update("""
                INSERT INTO projects (repo_url, branch, name, display_name, status)
                VALUES (?, ?, ?, ?, 'analyzing')
                ON DUPLICATE KEY UPDATE id = projects.id
                """, repoUrl, branch, name, name);
        return jdbc.queryForObject(
                "SELECT id FROM projects WHERE repo_url = ? AND branch = ? FOR UPDATE", Long.class, repoUrl, branch);
    }

    boolean hasActiveRun(long projectId) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM analysis_jobs WHERE project_id = ? AND active_slot = 1
                """, Long.class, projectId) > 0;
    }

    void enqueue(long projectId, String jobId) {
        jdbc.update("""
                INSERT INTO analysis_job_claims (project_id) VALUES (?)
                ON DUPLICATE KEY UPDATE project_id = analysis_job_claims.project_id
                """, projectId);
        jdbc.update("""
                INSERT INTO analysis_jobs (project_id, job_id, status, stage, progress_percent, message, active_slot)
                VALUES (?, ?, 'queued', ?, ?, ?, 1)
                """, projectId, jobId, AnalysisProgress.QUEUED.stage, AnalysisProgress.QUEUED.percent,
                AnalysisProgress.QUEUED.message);
    }

    Optional<Run> find(long projectId, String jobId) {
        if (jobId == null) {
            return jdbc.query(READ_STATUS + """
                    WHERE j.project_id = ? AND j.stage IS NOT NULL ORDER BY j.id DESC LIMIT 1
                    """, ROW, projectId).stream().findFirst();
        }
        return jdbc.query(READ_STATUS + "WHERE j.project_id = ? AND j.job_id = ? AND j.stage IS NOT NULL",
                ROW, projectId, jobId).stream().findFirst();
    }

    List<Ticket> pending() {
        return jdbc.query("SELECT id, project_id FROM analysis_jobs WHERE active_slot = 1 ORDER BY id",
                (rs, index) -> new Ticket(rs.getLong("id"), rs.getLong("project_id")));
    }

    boolean tryClaim(long projectId) {
        return !jdbc.queryForList("""
                SELECT project_id FROM analysis_job_claims WHERE project_id = ? FOR UPDATE SKIP LOCKED
                """, Long.class, projectId).isEmpty();
    }

    Optional<Run> findActive(Ticket ticket) {
        return jdbc.query(READ_FOR_WORKER + "WHERE j.id = ? AND j.project_id = ? AND j.active_slot = 1",
                ROW, ticket.id(), ticket.projectId()).stream().findFirst();
    }

    void rememberUpstream(Run run, String upstreamId) {
        jdbc.update("""
                UPDATE analysis_jobs SET upstream_job_id = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND active_slot = 1
                """, upstreamId, run.id());
    }

    void progress(Run run, AnalysisProgress step, int percent) {
        progress(run, step, percent, step.message);
    }

    void progress(Run run, AnalysisProgress step, int percent, String message) {
        jdbc.update("""
                UPDATE analysis_jobs SET status = 'processing', stage = ?, message = ?,
                    progress_percent = GREATEST(progress_percent, ?), elapsed_seconds = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND active_slot = 1
                """, step.stage, message, percent, run.currentElapsedSeconds(), run.id());
    }

    void saveUpstreamResult(Run run, String commitSha, String rawResult) {
        jdbc.update("""
                UPDATE analysis_jobs SET commit_sha = ?, raw_result = ?, stage = ?, message = ?,
                    progress_percent = ?, elapsed_seconds = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND active_slot = 1
                """, commitSha, rawResult, AnalysisProgress.SOURCE.stage, AnalysisProgress.SOURCE.message,
                AnalysisProgress.SOURCE.percent, run.currentElapsedSeconds(), run.id());
    }

    void rememberAffectedDocs(Run run, String json) {
        jdbc.update("UPDATE analysis_jobs SET affected_doc_ids = ? WHERE id = ? AND active_slot = 1", json, run.id());
    }

    void finish(Run run, AnalysisProgress step, String message, String errorCode) {
        String status = step == AnalysisProgress.COMPLETED ? "done" : "failed";
        jdbc.update("""
                UPDATE analysis_jobs SET status = ?, stage = ?, message = ?, error_code = ?, error_message = ?,
                    progress_percent = GREATEST(progress_percent, ?), elapsed_seconds = ?, active_slot = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND active_slot = 1
                """, status, step.stage, message, errorCode, errorCode == null ? null : message,
                step.percent, run.currentElapsedSeconds(), run.id());
    }
}
