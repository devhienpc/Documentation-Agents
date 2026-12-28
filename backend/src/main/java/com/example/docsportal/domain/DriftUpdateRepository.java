package com.example.docsportal.domain;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;

@Repository
public class DriftUpdateRepository {

    public record UpdateJob(long projectId, String jobId, String commitSha) {}

    public record JobStatusRow(String jobId, String status, String errorCode, String errorMessage) {}

    private final JdbcTemplate jdbc;

    public DriftUpdateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> lockProject(long projectId) {
        return jdbc.queryForMap("SELECT latest_commit_sha, status FROM projects WHERE id = ? FOR UPDATE", projectId);
    }

    public List<Map<String, Object>> lockOpenAlerts(long projectId) {
        return jdbc.queryForList("""
                SELECT * FROM drift_alerts
                WHERE project_id = ? AND status IN ('OPEN', 'UPDATING')
                ORDER BY id FOR UPDATE
                """, projectId);
    }

    public List<Map<String, Object>> lockJobAlerts(UpdateJob job) {
        return jdbc.queryForList("""
                SELECT * FROM drift_alerts
                WHERE project_id = ? AND update_job_id = ? AND status = 'UPDATING'
                ORDER BY id FOR UPDATE
                """, job.projectId(), job.jobId());
    }

    public void startJob(UpdateJob job, List<Long> alertIds) {
        int retried = jdbc.update("""
                UPDATE analysis_jobs
                SET status = 'processing', error_code = NULL, error_message = NULL, raw_result = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE project_id = ? AND job_id = ? AND commit_sha = ?
                """, job.projectId(), job.jobId(), job.commitSha());
        if (retried == 0) {
            jdbc.update("""
                    INSERT INTO analysis_jobs (project_id, job_id, commit_sha, status)
                    VALUES (?, ?, ?, 'processing')
                    """, job.projectId(), job.jobId(), job.commitSha());
        }
        for (Long alertId : alertIds) {
            int changed = jdbc.update("""
                    UPDATE drift_alerts SET status = 'UPDATING', update_job_id = ?
                    WHERE id = ? AND project_id = ? AND status = 'OPEN'
                    """, job.jobId(), alertId, job.projectId());
            if (changed != 1) {
                throw new IllegalStateException("Cannot claim drift alert " + alertId);
            }
        }
    }

    public boolean isProcessing(UpdateJob job) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM analysis_jobs
                WHERE project_id = ? AND job_id = ? AND commit_sha = ? AND status = 'processing'
                """, Integer.class, job.projectId(), job.jobId(), job.commitSha());
        return count != null && count == 1;
    }

    public void markJobDone(UpdateJob job, String rawResult) {
        int changed = jdbc.update("""
                UPDATE analysis_jobs SET status = 'done', raw_result = ?, error_code = NULL, error_message = NULL
                WHERE project_id = ? AND job_id = ? AND status = 'processing'
                """, rawResult, job.projectId(), job.jobId());
        if (changed != 1) {
            throw new IllegalStateException("Cannot complete drift job " + job.jobId());
        }
    }

    public void markJobFailed(UpdateJob job, String errorCode, String errorMessage) {
        String code = errorCode == null || errorCode.length() <= 64 ? errorCode : errorCode.substring(0, 64);
        int changed = jdbc.update("""
                UPDATE analysis_jobs SET status = 'failed', error_code = ?, error_message = ?
                WHERE project_id = ? AND job_id = ? AND status = 'processing'
                """, code, errorMessage, job.projectId(), job.jobId());
        if (changed == 1) {
            jdbc.update("""
                    UPDATE drift_alerts SET status = 'OPEN', update_job_id = NULL
                    WHERE project_id = ? AND update_job_id = ? AND status = 'UPDATING'
                    """, job.projectId(), job.jobId());
        }
    }

    public int resolveAlerts(UpdateJob job) {
        return jdbc.update("""
                UPDATE drift_alerts SET status = 'RESOLVED', update_job_id = NULL
                WHERE project_id = ? AND update_job_id = ? AND status = 'UPDATING'
                """, job.projectId(), job.jobId());
    }

    public void clearDocumentStale(long projectId, String docId) {
        jdbc.update("""
                UPDATE documents d SET is_stale = 0, stale_reason = NULL
                WHERE d.project_id = ? AND d.doc_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM drift_alerts a
                      WHERE a.project_id = d.project_id AND a.doc_id = d.doc_id
                        AND a.severity = 'MAJOR_DRIFT' AND a.status IN ('OPEN', 'UPDATING')
                  )
                """, projectId, docId);
    }

    public List<UpdateJob> findProcessingJobs() {
        return jdbc.query("""
                SELECT j.project_id, j.job_id, j.commit_sha
                FROM analysis_jobs j
                WHERE j.status = 'processing'
                  AND EXISTS (SELECT 1 FROM drift_alerts a
                              WHERE a.project_id = j.project_id AND a.update_job_id = j.job_id)
                ORDER BY j.id
                """, (rs, rowNum) -> new UpdateJob(rs.getLong("project_id"),
                rs.getString("job_id"), rs.getString("commit_sha")));
    }

    public int resetOrphanUpdatingAlerts() {
        return jdbc.update("""
                UPDATE drift_alerts a
                SET a.status = 'OPEN',
                    a.update_job_id = NULL,
                    a.updated_at = CURRENT_TIMESTAMP
                WHERE a.status = 'UPDATING'
                  AND (
                      a.update_job_id IS NULL
                      OR NOT EXISTS (
                          SELECT 1 FROM analysis_jobs j
                          WHERE j.project_id = a.project_id
                            AND j.job_id = a.update_job_id
                            AND j.status = 'processing'
                      )
                  )
                """);
    }

    public int resetStuckProcessingProjects() {
        return jdbc.update("""
                UPDATE projects p
                SET p.status = 'ready',
                    p.updated_at = CURRENT_TIMESTAMP
                WHERE LOWER(p.status) = 'processing'
                  AND NOT EXISTS (
                      SELECT 1 FROM analysis_jobs j
                      WHERE j.project_id = p.id
                        AND j.status = 'processing'
                  )
                """);
    }

    public void restoreProjectReadyIfNoActiveJobs(long projectId) {
        jdbc.update("""
                UPDATE projects p
                SET p.status = 'ready',
                    p.updated_at = CURRENT_TIMESTAMP
                WHERE p.id = ?
                  AND LOWER(p.status) = 'processing'
                  AND NOT EXISTS (
                      SELECT 1 FROM analysis_jobs j
                      WHERE j.project_id = p.id
                        AND j.status = 'processing'
                  )
                """, projectId);
    }

    public JobStatusRow findLatestFailedJob(long projectId, String commitSha) {
        List<JobStatusRow> rows = jdbc.query("""
                SELECT job_id, status, error_code, error_message
                FROM analysis_jobs
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND status = 'failed'
                ORDER BY id DESC
                LIMIT 1
                """, (rs, rowNum) -> new JobStatusRow(
                rs.getString("job_id"),
                rs.getString("status"),
                rs.getString("error_code"),
                rs.getString("error_message")
        ), projectId, commitSha);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public JobStatusRow findJob(long projectId, String jobId) {
        List<JobStatusRow> rows = jdbc.query("""
                SELECT job_id, status, error_code, error_message
                FROM analysis_jobs
                WHERE project_id = ?
                  AND job_id = ?
                LIMIT 1
                """, (rs, rowNum) -> new JobStatusRow(
                rs.getString("job_id"),
                rs.getString("status"),
                rs.getString("error_code"),
                rs.getString("error_message")
        ), projectId, jobId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
