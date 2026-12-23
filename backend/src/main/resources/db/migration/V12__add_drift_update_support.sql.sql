ALTER TABLE projects
    ADD COLUMN current_commit_sha VARCHAR(64) DEFAULT NULL
        AFTER latest_commit_sha,
    ADD COLUMN is_stale TINYINT(1) NOT NULL DEFAULT 0
        AFTER status;

ALTER TABLE drift_alerts
    ADD COLUMN update_job_id VARCHAR(128) NULL,
    ADD INDEX idx_drift_alerts_update_job (update_job_id);

UPDATE drift_alerts
SET status = 'RESOLVED'
WHERE status = 'CLOSED';

UPDATE projects p
SET current_commit_sha = latest_commit_sha,
    is_stale = EXISTS (
        SELECT 1
        FROM documents d
        WHERE d.project_id = p.id
          AND d.is_stale = 1
    );