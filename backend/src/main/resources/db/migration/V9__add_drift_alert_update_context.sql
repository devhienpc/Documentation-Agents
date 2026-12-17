ALTER TABLE drift_alerts
    ADD COLUMN source_owner VARCHAR(39) NULL,
    ADD COLUMN source_repo VARCHAR(100) NULL,
    ADD COLUMN source_branch VARCHAR(255) NULL,
    ADD COLUMN changed_files JSON NULL;