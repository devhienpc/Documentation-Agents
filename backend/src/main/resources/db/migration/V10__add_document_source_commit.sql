ALTER TABLE documents
    ADD COLUMN source_commit_sha VARCHAR(40) NULL;

UPDATE documents d
    JOIN projects p ON p.id = d.project_id
    SET d.source_commit_sha = p.latest_commit_sha
WHERE d.source_commit_sha IS NULL;