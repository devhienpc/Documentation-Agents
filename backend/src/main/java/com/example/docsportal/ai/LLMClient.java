package com.example.docsportal.ai;

/**
 * Interface trừu tượng cho việc gọi LLM (hỏi đáp tài liệu).
 */
public interface LLMClient {

    /**
     * Gửi prompt tới LLM và nhận câu trả lời.
     *
     * @param systemPrompt system prompt (đọc từ thư mục prompts/)
     * @param userMessage  câu hỏi của người dùng kèm ngữ cảnh
     * @return nội dung phản hồi từ LLM
     */
    String chat(String systemPrompt, String userMessage);

    /**
     * Tên model đang cấu hình để ghi nhận vào báo cáo đánh giá.
     */
    default String modelName() {
        return "unknown";
    }
}