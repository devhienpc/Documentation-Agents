ALTER TABLE analysis_jobs
    ADD COLUMN job_kind VARCHAR(16) NOT NULL DEFAULT 'legacy',
    DROP INDEX uk_analysis_jobs_job_id,
    ADD UNIQUE KEY uk_analysis_jobs_project_job_id (project_id, job_id);

UPDATE analysis_jobs j
JOIN drift_alerts a ON a.project_id = j.project_id AND a.update_job_id = j.job_id
SET j.job_kind = 'drift';
