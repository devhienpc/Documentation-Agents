
CREATE TABLE code_map_node_snapshots (
                                         id BIGINT AUTO_INCREMENT PRIMARY KEY,
                                         project_id BIGINT NOT NULL,
                                         commit_sha VARCHAR(64) NOT NULL,
                                         node_id VARCHAR(128) NOT NULL,
                                         name VARCHAR(255) NOT NULL,
                                         file_path VARCHAR(512) NOT NULL,
                                         start_line INT NOT NULL,
                                         end_line INT NOT NULL,

                                         CONSTRAINT fk_node_snapshots_project
                                             FOREIGN KEY (project_id)
                                                 REFERENCES projects(id)
                                                 ON DELETE CASCADE,

                                         UNIQUE KEY uk_node_snapshot
                                             (project_id, commit_sha, node_id),

                                         INDEX idx_node_snapshot_commit
                                             (project_id, commit_sha)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_bin;


CREATE TABLE doc_source_nodes (
                                  id BIGINT AUTO_INCREMENT PRIMARY KEY,
                                  project_id BIGINT NOT NULL,
                                  commit_sha VARCHAR(64) NOT NULL,
                                  doc_id VARCHAR(128) NOT NULL,
                                  node_id VARCHAR(128) NOT NULL,

                                  CONSTRAINT fk_doc_source_nodes_project
                                      FOREIGN KEY (project_id)
                                          REFERENCES projects(id)
                                          ON DELETE CASCADE,

                                  UNIQUE KEY uk_doc_source_node
                                      (project_id, commit_sha, doc_id, node_id),

                                  INDEX idx_doc_source_node_lookup
                                      (project_id, commit_sha, node_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
  COLLATE=utf8mb4_bin;
