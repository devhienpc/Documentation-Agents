ALTER TABLE analysis_jobs
    ADD COLUMN error_code VARCHAR(64) NULL AFTER status;

ALTER TABLE analysis_jobs
    ADD COLUMN raw_result LONGTEXT NULL AFTER error_message;