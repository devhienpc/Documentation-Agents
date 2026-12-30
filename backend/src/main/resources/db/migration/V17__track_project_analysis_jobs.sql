ALTER TABLE analysis_jobs
    ADD COLUMN stage VARCHAR(32) NULL,
    ADD COLUMN progress_percent SMALLINT NOT NULL DEFAULT 0,
    ADD COLUMN message VARCHAR(255) NULL,
    ADD COLUMN elapsed_seconds BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN upstream_job_id VARCHAR(128) NULL,
    ADD COLUMN affected_doc_ids LONGTEXT NULL,
    ADD COLUMN active_slot TINYINT NULL,
    ADD UNIQUE KEY uk_analysis_jobs_active_project (project_id, active_slot),
    ADD INDEX ix_analysis_jobs_queue (active_slot, id);

CREATE TABLE analysis_job_claims (
    project_id BIGINT NOT NULL PRIMARY KEY,
    CONSTRAINT fk_analysis_claim_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
);
