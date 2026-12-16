package com.example.docsportal.ai;

import com.example.docsportal.search.DocSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatAgentServiceTest {

    @Test
    void askReturnsParsedResponseAndRepairsMalformedJson() {
        AtomicInteger callCount = new AtomicInteger(0);
        LLMClient stubLlm = (systemPrompt, userMessage) -> {
            if (callCount.incrementAndGet() == 1) {
                return "Day la cau tra loi bi sai format JSON khong co dau ngoac";
            }
            return """
                    {
                      "answer": "Endpoint đăng nhập là POST /api/auth/login [server/routes/auth.js:9-28].",
                      "citations": [
                        { "file_path": "server/routes/auth.js", "start_line": 9, "end_line": 28 }
                      ],
                      "found": true
                    }
                    """;
        };

        DocSearchService stubSearch = new DocSearchService(null, null, null) {
            @Override
            public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi, int k) {
                return List.of(new DocSearchResult(
                        "doc-auth-01#0#0", "doc-auth-01", "Auth", "endpoint",
                        "endpoint: POST /api/auth/login", 0.9,
                        List.of("node-login"),
                        List.of(new NodeSummary("node-login", "loginHandler", "server/routes/auth.js", 9, 28))
                ));
            }
        };

        ChatAgentService service = new ChatAgentService(stubLlm, stubSearch, null, new ObjectMapper());
        ChatAgentService.ChatResponse response = service.ask(1L, null, "sha-1", "Endpoint đăng nhập?", "v1");

        assertTrue(response.found());
        assertEquals(1, response.citations().size());
        assertEquals("server/routes/auth.js", response.citations().get(0).filePath());
        assertEquals(2, callCount.get());
    }

    @Test
    void askReturnsNotFoundWhenModelFlagsFoundFalse() {
        LLMClient stubLlm = (systemPrompt, userMessage) ->
                "{\"answer\": \"Không có\", \"citations\": [], \"found\": false}";

        DocSearchService stubSearch = new DocSearchService(null, null, null) {
            @Override
            public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi, int k) {
                return List.of(new DocSearchResult(
                        "doc-auth-01#0#0", "doc-auth-01", "Auth", "endpoint",
                        "endpoint: POST /api/auth/login", 0.1, List.of(), List.of()
                ));
            }
        };

        ChatAgentService service = new ChatAgentService(stubLlm, stubSearch, null, new ObjectMapper());
        ChatAgentService.ChatResponse response = service.ask(1L, null, "sha-1", "VNPay cấu hình ở đâu?", "v1");

        assertFalse(response.found());
        assertEquals(ChatAgentService.NOT_FOUND_MSG, response.answer());
        assertTrue(response.citations().isEmpty());
    }

    @Test
    void askNeverLeaksRawToolCallJsonIntoAnswerAndEnsuresInlineCitations() {
        AtomicInteger callCount = new AtomicInteger(0);
        LLMClient stubLlm = (systemPrompt, userMessage) -> {
            if (callCount.incrementAndGet() == 1) {
                return "{\"tool\": \"tim_trong_tai_lieu\", \"args\": {\"cau_hoi\": \"đăng nhập login auth\"}}";
            }
            return """
                    {
                      "answer": "Luồng đăng nhập xác thực mật khẩu và ký JWT token trả về cho client.",
                      "citations": [
                        { "file_path": "server/routes/auth.js", "start_line": 55, "end_line": 81 }
                      ],
                      "found": true
                    }
                    """;
        };

        DocSearchService stubSearch = new DocSearchService(null, null, null) {
            @Override
            public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi, int k) {
                return List.of(new DocSearchResult(
                        "doc_fn_login#0#0", "doc_fn_login", "POST /login", "Luồng xử lý",
                        "Xác thực email, mật khẩu và trả JWT token", 0.88,
                        List.of("fn_login"),
                        List.of(new NodeSummary("fn_login", "POST /login", "server/routes/auth.js", 55, 81))
                ));
            }
        };

        ChatAgentService service = new ChatAgentService(stubLlm, stubSearch, null, new ObjectMapper());
        ChatAgentService.ChatResponse response = service.ask(1L, null, "sha-1", "Luồng đăng nhập hoạt động như thế nào?", "v1");

        assertTrue(response.found());
        assertFalse(response.answer().contains("\"tool\""));
        assertTrue(response.answer().contains("[server/routes/auth.js:55-81]"),
                "Câu trả lời phải luôn có thẻ trích dẫn [file:start-end] để UI tạo nút bấm mở code");
        assertEquals(1, response.citations().size());
        assertEquals(55, response.citations().get(0).startLine());
        assertEquals(81, response.citations().get(0).endLine());
    }
}