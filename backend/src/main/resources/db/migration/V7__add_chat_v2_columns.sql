-- Chat V2 (Tuần 4 - Vân): bổ sung cột user_id, warning, prompt_version, model, tool_calls_count cho chat_messages.
-- Lưu ý: bảng users do Vy tạo ở migration riêng; khi ghép với nhánh Vy, nếu trùng số V6 thì đổi tên file này thành V7.
ALTER TABLE chat_messages
    ADD COLUMN user_id BIGINT NULL AFTER project_id,
    ADD COLUMN warning VARCHAR(255) NULL AFTER citations,
    ADD COLUMN prompt_version VARCHAR(16) NULL AFTER warning,
    ADD COLUMN model VARCHAR(128) NULL AFTER prompt_version,
    ADD COLUMN tool_calls_count INT NULL AFTER model,
    ADD INDEX idx_chat_messages_user_id (user_id);
