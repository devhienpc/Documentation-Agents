-- V15__widen_doc_id_and_alert_paths.sql: Mở rộng các cột doc_id từ VARCHAR(128) lên VARCHAR(300)
-- để tránh lỗi Data truncation khi analyzer trả về doc_id dài (vẫn an toàn dưới giới hạn InnoDB index 3072 bytes
-- cho uk_doc_source_node (project_id, commit_sha, doc_id, node_id)), đồng thời đồng bộ doc_path/file_path của drift_alerts lên VARCHAR(512).

ALTER TABLE documents
    MODIFY COLUMN doc_id VARCHAR(300) NOT NULL;

ALTER TABLE doc_source_nodes
    MODIFY COLUMN doc_id VARCHAR(300) NOT NULL;

ALTER TABLE drift_alerts
    MODIFY COLUMN doc_id VARCHAR(300) NULL,
    MODIFY COLUMN doc_path VARCHAR(512) NULL,
    MODIFY COLUMN file_path VARCHAR(512) NULL;
