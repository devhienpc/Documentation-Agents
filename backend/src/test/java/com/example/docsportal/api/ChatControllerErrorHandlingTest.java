package com.example.docsportal.api;

import com.example.docsportal.ai.ChatAgentService;
import com.example.docsportal.ai.LLMErrorCode;
import com.example.docsportal.ai.LLMException;
import com.example.docsportal.domain.ChatMessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatControllerErrorHandlingTest {

    private record SavedMsg(long projectId, Long userId, String sessionId, String role, String content) {}

    private Supplier<ChatAgentService.ChatResponse> askBehavior;
    private List<SavedMsg> savedMessages;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ChatAgentService stubAgent = new ChatAgentService(null, null, null, new ObjectMapper()) {
            @Override
            public String getModelName() {
                return "gemini-3.5-flash-lite";
            }

            @Override
            public ChatResponse ask(Long projectId, String repoUrl, String commitSha, String question, String promptVersion) {
                return askBehavior.get();
            }
        };

        ChatAccessGuard guard = new ChatAccessGuard(null);
        savedMessages = new ArrayList<>();
        ChatMessageRepository repo = new ChatMessageRepository(null) {
            @Override
            public void save(long projectId, Long userId, String sessionId, String role, String content,
                             String citationsJson, String warning, String promptVersion, String model,
                             Integer toolCallsCount) {
                savedMessages.add(new SavedMsg(projectId, userId, sessionId, role, content));
            }
        };

        ChatController controller = new ChatController(stubAgent, guard, repo, new ObjectMapper());
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @Test
    void llmUnavailableReturns503WithCommonErrorSchemaAndPreservesUserQuestion() throws Exception {
        askBehavior = () -> {
            throw LLMException.unavailable("Không kết nối được dịch vụ AI.", null);
        };

        mockMvc.perform(post("/api/chat")
                        .header("X-User-Role", "DEV")
                        .header("X-User-Id", "7")
                        .header("X-Request-Id", "req-offline-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"project_id\":1,\"question\":\"Endpoint login ở đâu?\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.code").value(LLMErrorCode.LLM_UNAVAILABLE.name()))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.request_id").value("req-offline-1"))
                .andExpect(jsonPath("$.path").value("/api/chat"))
                .andExpect(jsonPath("$.details").isMap());

        assertEquals(1, savedMessages.size());
        assertEquals("user", savedMessages.get(0).role());
        assertEquals("Endpoint login ở đâu?", savedMessages.get(0).content());
        assertEquals(7L, savedMessages.get(0).userId());
    }

    @Test
    void llmTimeoutReturns504WithCommonErrorSchemaAndPreservesUserQuestion() throws Exception {
        askBehavior = () -> {
            throw LLMException.timeout("Quá thời gian chờ", null);
        };

        mockMvc.perform(post("/api/projects/2/chat")
                        .header("X-User-Role", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Luồng auth?\"}"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.status").value(504))
                .andExpect(jsonPath("$.code").value(LLMErrorCode.LLM_TIMEOUT.name()))
                .andExpect(jsonPath("$.request_id").isNotEmpty())
                .andExpect(jsonPath("$.path").value("/api/projects/2/chat"));

        assertEquals(1, savedMessages.size());
        assertEquals("user", savedMessages.get(0).role());
        assertEquals("Luồng auth?", savedMessages.get(0).content());
    }

    @Test
    void rateLimitedReturns429WithRetryAfterInDetailsAndHeader() throws Exception {
        askBehavior = () -> {
            throw LLMException.rateLimited(15, null);
        };

        mockMvc.perform(post("/api/chat")
                        .header("X-User-Role", "DEV")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"project_id\":1,\"question\":\"Rate limit test\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "15"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.code").value(LLMErrorCode.RATE_LIMITED.name()))
                .andExpect(jsonPath("$.details.retry_after_seconds").value(15));

        assertEquals(1, savedMessages.size());
        assertEquals("user", savedMessages.get(0).role());
    }

    @Test
    void badOutputReturns502AndPreservesUserQuestion() throws Exception {
        askBehavior = () -> {
            throw LLMException.badOutput("AI trả sai JSON", null);
        };

        mockMvc.perform(post("/api/chat")
                        .header("X-User-Role", "DEV")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"project_id\":1,\"question\":\"Bad output test\"}"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.code").value(LLMErrorCode.LLM_BAD_OUTPUT.name()));

        assertEquals(1, savedMessages.size());
        assertEquals("user", savedMessages.get(0).role());
    }

    @Test
    void blankQuestionReturns400ValidationErrorWithFieldInDetails() throws Exception {
        mockMvc.perform(post("/api/chat")
                        .header("X-User-Role", "DEV")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"project_id\":1,\"question\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.path").value("/api/chat"))
                .andExpect(jsonPath("$.details.field").value("question"));

        assertEquals(0, savedMessages.size());
    }
}
