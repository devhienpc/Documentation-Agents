package com.example.docsportal.ai;

/**
 * Interface trừu tượng cho việc gọi LLM (hỏi đáp tài liệu).
 */
public interface LLMClient {

    record UsageMetadata(int inputTokens, int outputTokens, int totalTokens) {
        public static final UsageMetadata ZERO = new UsageMetadata(0, 0, 0);

        public UsageMetadata {
            inputTokens = Math.max(0, inputTokens);
            outputTokens = Math.max(0, outputTokens);
            totalTokens = Math.max(0, totalTokens);
        }
    }

    record ChatResult(String text, UsageMetadata usageMetadata) {
        public ChatResult {
            usageMetadata = usageMetadata == null ? UsageMetadata.ZERO : usageMetadata;
        }
    }

    /**
     * Gửi prompt tới LLM và nhận câu trả lời.
     *
     * @param systemPrompt system prompt (đọc từ thư mục prompts/)
     * @param userMessage  câu hỏi của người dùng kèm ngữ cảnh
     * @return nội dung phản hồi từ LLM
     */
    String chat(String systemPrompt, String userMessage);

    /**
     * Gửi prompt và trả về cả usage metadata nếu client hỗ trợ.
     */
    default ChatResult chatWithUsage(String systemPrompt, String userMessage) {
        return new ChatResult(chat(systemPrompt, userMessage), UsageMetadata.ZERO);
    }

    /**
     * Tên model đang cấu hình để ghi nhận vào báo cáo đánh giá.
     */
    default String modelName() {
        return "unknown";
    }
}