CREATE TABLE IF NOT EXISTS analysis_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    job_id VARCHAR(128) NOT NULL,
    commit_sha VARCHAR(64),
    status VARCHAR(32) NOT NULL DEFAULT 'processing',
    error_message TEXT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_analysis_jobs_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE KEY uk_analysis_jobs_job_id (job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS source_files (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    file_path VARCHAR(512) NOT NULL,
    content LONGTEXT NOT NULL,
    total_lines INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_source_files_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE KEY uk_source_files_project_commit_path (project_id, commit_sha, file_path(255)),
    INDEX idx_source_files_file_path (file_path(255))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE node_calls
    ADD COLUMN caller_pk BIGINT NULL AFTER project_id,
    ADD COLUMN callee_pk BIGINT NULL AFTER callee_node_id,
    ADD COLUMN analysis_status VARCHAR(32) NOT NULL DEFAULT 'analyzed' AFTER callee_pk,
    ADD CONSTRAINT fk_node_calls_caller_pk FOREIGN KEY (caller_pk) REFERENCES code_map_nodes(id) ON DELETE SET NULL,
    ADD CONSTRAINT fk_node_calls_callee_pk FOREIGN KEY (callee_pk) REFERENCES code_map_nodes(id) ON DELETE SET NULL;