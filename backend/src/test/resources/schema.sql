CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(100) NOT NULL UNIQUE,
    email VARCHAR(255) NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'VIEWER',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS projects (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    repo_url VARCHAR(512) NOT NULL,
    name VARCHAR(255) NOT NULL,
    display_name VARCHAR(255) NOT NULL DEFAULT 'project',
    branch VARCHAR(255) NOT NULL DEFAULT 'main',
    tracked_branch VARCHAR(255) NULL,
    latest_commit_sha VARCHAR(64),
    current_commit_sha VARCHAR(64),
    is_stale TINYINT(1) NOT NULL DEFAULT 0,
    last_job_id VARCHAR(128),
    status VARCHAR(32) NOT NULL DEFAULT 'analyzing',
    last_analyzed_at TIMESTAMP NULL DEFAULT NULL,
    created_by BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (repo_url, branch)
);

CREATE TABLE IF NOT EXISTS documents (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    doc_id VARCHAR(128) NOT NULL,
    title VARCHAR(512) NOT NULL,
    path VARCHAR(512) NOT NULL,
    markdown LONGTEXT,
    mermaid_diagram TEXT,
    source_node_ids JSON,
    is_stale TINYINT(1) NOT NULL DEFAULT 0,
    stale_reason TEXT NULL,
    source_commit_sha VARCHAR(40) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_documents_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, doc_id)
);

CREATE TABLE IF NOT EXISTS doc_specs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    document_id BIGINT NOT NULL,
    spec_key VARCHAR(255) NOT NULL,
    spec_value TEXT NOT NULL,
    CONSTRAINT fk_doc_specs_document FOREIGN KEY (document_id) REFERENCES documents(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS code_map_nodes (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    node_id VARCHAR(128) NOT NULL,
    name VARCHAR(255) NOT NULL,
    file_path VARCHAR(512) NOT NULL,
    start_line INT NOT NULL,
    end_line INT NOT NULL,
    CONSTRAINT fk_code_map_nodes_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, node_id)
);

CREATE TABLE IF NOT EXISTS node_calls (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    caller_pk BIGINT NULL,
    caller_node_id VARCHAR(128) NOT NULL,
    callee_node_id VARCHAR(128) NOT NULL,
    callee_pk BIGINT NULL,
    analysis_status VARCHAR(32) NOT NULL DEFAULT 'analyzed',
    CONSTRAINT fk_node_calls_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, caller_node_id, callee_node_id)
);

CREATE TABLE IF NOT EXISTS chunks (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    document_id BIGINT NULL,
    node_id VARCHAR(128) NULL,
    file_path VARCHAR(512) NULL,
    start_line INT NULL,
    end_line INT NULL,
    content LONGTEXT NOT NULL,
    qdrant_point_id VARCHAR(64) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chunks_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS chat_messages (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    user_id BIGINT NULL,
    session_id VARCHAR(128) NOT NULL,
    role VARCHAR(32) NOT NULL,
    content LONGTEXT NOT NULL,
    citations JSON NULL,
    warning VARCHAR(255) NULL,
    prompt_version VARCHAR(16) NULL,
    model VARCHAR(128) NULL,
    tool_calls_count INT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_chat_messages_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS analysis_jobs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    job_id VARCHAR(128) NOT NULL UNIQUE,
    commit_sha VARCHAR(64),
    status VARCHAR(32) NOT NULL DEFAULT 'processing',
    error_message TEXT NULL,
    error_code VARCHAR(64) NULL,
    raw_result LONGTEXT NULL,
    stage VARCHAR(32) NULL,
    progress_percent SMALLINT NOT NULL DEFAULT 0,
    message VARCHAR(255) NULL,
    elapsed_seconds BIGINT NOT NULL DEFAULT 0,
    upstream_job_id VARCHAR(128) NULL,
    affected_doc_ids LONGTEXT NULL,
    active_slot TINYINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (project_id, active_slot),
    CONSTRAINT fk_analysis_jobs_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS analysis_job_claims (
    project_id BIGINT PRIMARY KEY,
    CONSTRAINT fk_analysis_claim_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS source_files (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    file_path VARCHAR(512) NOT NULL,
    content LONGTEXT NOT NULL,
    total_lines INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_source_files_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, commit_sha, file_path)
);

CREATE TABLE IF NOT EXISTS drift_alerts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    alert_code VARCHAR(64) NOT NULL,
    severity VARCHAR(32) NOT NULL DEFAULT 'MAJOR_DRIFT',
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    doc_id VARCHAR(128) NULL,
    doc_path VARCHAR(255) NULL,
    node_id VARCHAR(128) NULL,
    file_path VARCHAR(255) NULL,
    base_commit_sha VARCHAR(128) NULL,
    head_commit_sha VARCHAR(128) NULL,
    title VARCHAR(255) NOT NULL,
    reason TEXT NULL,
    source_owner VARCHAR(39) NULL,
    source_repo VARCHAR(100) NULL,
    source_branch VARCHAR(255) NULL,
    changed_files JSON NULL,
    update_job_id VARCHAR(128) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_drift_alerts_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, alert_code)
);

CREATE TABLE IF NOT EXISTS code_map_node_snapshots (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    node_id VARCHAR(128) NOT NULL,
    name VARCHAR(255) NOT NULL,
    file_path VARCHAR(512) NOT NULL,
    start_line INT NOT NULL,
    end_line INT NOT NULL,
    CONSTRAINT fk_node_snapshots_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, commit_sha, node_id)
);

CREATE TABLE IF NOT EXISTS doc_source_nodes (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    project_id BIGINT NOT NULL,
    commit_sha VARCHAR(64) NOT NULL,
    doc_id VARCHAR(128) NOT NULL,
    node_id VARCHAR(128) NOT NULL,
    CONSTRAINT fk_doc_source_nodes_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE,
    UNIQUE (project_id, commit_sha, doc_id, node_id)
);

INSERT IGNORE INTO projects (id, repo_url, name, display_name, branch, latest_commit_sha, status)
VALUES (1, 'https://github.com/LeMinhSang2k5/TodoAppCloud.git', 'TodoAppCloud', 'TodoAppCloud', 'main', '58629bb3d8713716511c1c59263c3f8c86816474', 'ready');

INSERT IGNORE INTO code_map_node_snapshots (project_id, commit_sha, node_id, name, file_path, start_line, end_line)
VALUES (1, '58629bb3d8713716511c1c59263c3f8c86816474', 'fn_server_middleware_auth_require_auth', 'requireAuth', 'server/middleware/auth.js', 5, 19);

INSERT IGNORE INTO doc_source_nodes (project_id, commit_sha, doc_id, node_id)
VALUES (1, '58629bb3d8713716511c1c59263c3f8c86816474', 'doc_module_feature_auth', 'fn_server_middleware_auth_require_auth');
