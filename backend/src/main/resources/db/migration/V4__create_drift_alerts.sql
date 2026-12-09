CREATE TABLE IF NOT EXISTS drift_alerts (
    id BIGINT NOT NULL AUTO_INCREMENT,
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
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_drift_alerts_project_code (project_id, alert_code),
    KEY idx_drift_alerts_project_status (project_id, status),
    CONSTRAINT fk_drift_alerts_project FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- mock data
INSERT INTO drift_alerts (
    project_id, alert_code, severity, status,
    doc_id, doc_path, node_id, file_path,
    base_commit_sha, head_commit_sha, title, reason
)
SELECT
    p.id,
    'DRIFT-MOCK-001',
    'MAJOR_DRIFT',
    'OPEN',
    'doc_auth_routes',
    'modules/server/routes/auth.md',
    'fn_server_routes_auth_sign_token',
    'server/routes/auth.js',
    'e556cb3',
    'f9a12b4c',
    'Tài liệu có thể đã cũ do mã nguồn vừa thay đổi',
    'Hàm signToken và POST /login tại server/routes/auth.js đã thay đổi thời hạn JWT token và bổ sung kiểm tra trạng thái khóa tài khoản ở commit f9a12b4c.'
FROM projects p
LIMIT 1
ON DUPLICATE KEY UPDATE
    severity = VALUES(severity),
    status = VALUES(status),
    title = VALUES(title),
    reason = VALUES(reason);

INSERT INTO drift_alerts (
    project_id, alert_code, severity, status,
    doc_id, doc_path, node_id, file_path,
    base_commit_sha, head_commit_sha, title, reason
)
SELECT
    p.id,
    'DRIFT-MOCK-002',
    'MINOR_DRIFT',
    'OPEN',
    'doc_tasks_service',
    'modules/server/services/tasks.md',
    'fn_server_services_tasks_create',
    'server/services/taskService.js',
    'e556cb3',
    'f9a12b4c',
    'Tham số tùy chọn mới trong luồng tạo task',
    'Bổ sung thêm trường priority mặc định khi tạo task; mô tả tài liệu hiện tại chưa liệt kê giá trị mặc định này.'
FROM projects p
LIMIT 1
ON DUPLICATE KEY UPDATE
    severity = VALUES(severity),
    status = VALUES(status),
    title = VALUES(title),
    reason = VALUES(reason);