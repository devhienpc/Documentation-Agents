-- Lưu nhánh chính được theo dõi (tracked_branch) cho từng project.
-- Phân tích các nhánh phụ (khác tracked_branch) sẽ chỉ so sánh và báo drift,
-- không ghi đè tài liệu hay latest_commit_sha của nhánh chính.
ALTER TABLE projects
    ADD COLUMN tracked_branch VARCHAR(255) NULL;
