-- V14__widen_node_id_columns.sql: Mở rộng các cột node_id từ VARCHAR(128) lên VARCHAR(350)
-- để tránh lỗi Data truncation khi analyzer trả về node_id dài,
-- đồng thời vẫn nằm trong giới hạn InnoDB index 3072 bytes (utf8mb4) cho uk_node_calls_project_caller_callee.

ALTER TABLE code_map_nodes
    MODIFY COLUMN node_id VARCHAR(350) NOT NULL;

ALTER TABLE node_calls
    MODIFY COLUMN caller_node_id VARCHAR(350) NOT NULL,
    MODIFY COLUMN callee_node_id VARCHAR(350) NOT NULL;

ALTER TABLE chunks
    MODIFY COLUMN node_id VARCHAR(350) NULL;

ALTER TABLE drift_alerts
    MODIFY COLUMN node_id VARCHAR(350) NULL;

ALTER TABLE code_map_node_snapshots
    MODIFY COLUMN node_id VARCHAR(350) NOT NULL;

ALTER TABLE doc_source_nodes
    MODIFY COLUMN node_id VARCHAR(350) NOT NULL;
