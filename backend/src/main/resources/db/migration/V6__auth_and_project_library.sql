CREATE TABLE IF NOT EXISTS users (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(100) NOT NULL,
    email VARCHAR(255) NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'VIEWER',
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_users_username (username),
    UNIQUE KEY uk_users_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE projects
    ADD COLUMN display_name VARCHAR(255) NULL AFTER name,
    ADD COLUMN branch VARCHAR(255) NOT NULL DEFAULT 'main' AFTER display_name,
    ADD COLUMN last_analyzed_at TIMESTAMP NULL AFTER status,
    ADD COLUMN created_by BIGINT NULL AFTER last_analyzed_at;

UPDATE projects
SET display_name = name
WHERE display_name IS NULL;

ALTER TABLE projects
    MODIFY COLUMN display_name VARCHAR(255) NOT NULL;

-- Chuẩn hóa status cũ
UPDATE projects
SET status = 'analyzing'
WHERE status IS NULL
   OR LOWER(TRIM(status)) IN ('pending', 'processing', '');

UPDATE projects
SET status = LOWER(TRIM(status))
WHERE LOWER(TRIM(status)) IN ('analyzing', 'ready', 'failed');

UPDATE projects
SET status = 'analyzing'
WHERE status NOT IN ('analyzing', 'ready', 'failed');

ALTER TABLE projects
    MODIFY COLUMN status VARCHAR(32) NOT NULL DEFAULT 'analyzing';

DELETE p1 FROM projects p1
JOIN projects p2
  ON p1.repo_url = p2.repo_url
 AND p1.branch = p2.branch
 AND p1.id > p2.id;

ALTER TABLE projects
    DROP INDEX uk_projects_repo_url,
    ADD UNIQUE KEY uk_projects_repo_branch (repo_url, branch),
    ADD CONSTRAINT fk_projects_created_by FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE SET NULL;