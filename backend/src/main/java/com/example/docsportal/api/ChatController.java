package com.example.docsportal.api;

import com.example.docsportal.ai.ChatAgentService;
import com.example.docsportal.domain.ChatMessageRepository;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ChatAgentService chatAgentService;
    private final ChatAccessGuard accessGuard;
    private final ChatMessageRepository chatMessageRepository;
    private final ObjectMapper objectMapper;

    public ChatController(
            ChatAgentService chatAgentService,
            ChatAccessGuard accessGuard,
            ChatMessageRepository chatMessageRepository,
            ObjectMapper objectMapper
    ) {
        this.chatAgentService = chatAgentService;
        this.accessGuard = accessGuard;
        this.chatMessageRepository = chatMessageRepository;
        this.objectMapper = objectMapper;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatRequest(
            @JsonProperty("project_id") Long snakeProjectId,
            @JsonProperty("projectId") Long camelProjectId,
            @JsonProperty("question") String question,
            @JsonProperty("message") String message,
            @JsonProperty("commit_sha") String commitSha,
            @JsonProperty("session_id") String sessionId,
            @JsonProperty("promptVersion") String camelPromptVersion,
            @JsonProperty("prompt_version") String snakePromptVersion
    ) {
        public String resolvedQuestion() {
            if (question != null && !question.isBlank()) return question.trim();
            if (message != null && !message.isBlank()) return message.trim();
            return "";
        }

        public long resolvedProjectId(long fallbackId) {
            if (snakeProjectId != null && snakeProjectId > 0) return snakeProjectId;
            if (camelProjectId != null && camelProjectId > 0) return camelProjectId;
            return fallbackId;
        }

        public String resolvedPromptVersion() {
            if (camelPromptVersion != null && !camelPromptVersion.isBlank()) return camelPromptVersion;
            return snakePromptVersion;
        }
    }

    public record ChatApiResponse(
            @JsonProperty("answer") String answer,
            @JsonProperty("citations") List<ChatAgentService.Citation> citations,
            @JsonProperty("found") boolean found,
            @JsonProperty("warning") String warning,
            @JsonProperty("promptVersion") String promptVersion,
            @JsonProperty("model") String model,
            @JsonProperty("toolCallsCount") int toolCallsCount,
            @JsonProperty("prompt_version") String promptVersionSnake,
            @JsonProperty("tokensUsed") int tokensUsed
    ) {}

    @PostMapping("/projects/{id}/chat")
    public ChatApiResponse chatByProject(
            @PathVariable("id") long projectId,
            @RequestBody ChatRequest request,
            HttpServletRequest httpRequest
    ) {
        return executeChat(projectId, request, httpRequest);
    }

    /**
     * Hỗ trợ đồng thời endpoint {@code POST /api/chat} mà frontend {@code chatApi.ts} đang gọi.
     */
    @PostMapping("/chat")
    public ChatApiResponse chatFromBody(@RequestBody ChatRequest request, HttpServletRequest httpRequest) {
        long projectId = request == null ? 1L : request.resolvedProjectId(1L);
        return executeChat(projectId, request, httpRequest);
    }

    private ChatApiResponse executeChat(long projectId, ChatRequest request, HttpServletRequest httpRequest) {
        // 401 nếu chưa đăng nhập, 403 nếu không phải DEV/ADMIN (VIEWER)
        ChatAccessGuard.CurrentUser user = accessGuard.authorize(httpRequest);

        String q = request == null ? "" : request.resolvedQuestion();
        if (q.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question không được để trống");
        }

        ChatAgentService.ChatResponse res = chatAgentService.ask(
                projectId,
                null,
                request.commitSha(),
                q,
                request.resolvedPromptVersion()
        );

        persist(projectId, user, request.sessionId(), q, res);

        return new ChatApiResponse(
                res.answer(),
                res.citations(),
                res.found(),
                res.warning(),
                res.promptVersion(),
                res.model(),
                res.toolCallsCount(),
                res.promptVersion(),
                res.tokensUsed()
        );
    }

    private void persist(long projectId, ChatAccessGuard.CurrentUser user, String sessionId, String question,
                         ChatAgentService.ChatResponse res) {
        String session = (sessionId == null || sessionId.isBlank())
                ? (user.id() != null ? "user-" + user.id() : "anon") + "-project-" + projectId
                : sessionId;
        try {
            chatMessageRepository.save(projectId, user.id(), session, "user", question,
                    null, null, res.promptVersion(), res.model(), null);
            chatMessageRepository.save(projectId, user.id(), session, "assistant", res.answer(),
                    objectMapper.writeValueAsString(res.citations()), res.warning(),
                    res.promptVersion(), res.model(), res.toolCallsCount());
        } catch (Exception e) {
            // Lỗi lưu lịch sử không được làm hỏng câu trả lời
            log.warn("Không lưu được lịch sử chat (user_id={}): {}", user.id(), e.getMessage());
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "Tham số câu hỏi không hợp lệ";
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", msg, "message", msg));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> handleChatStateError(IllegalStateException ex) {
        String msg = ex.getMessage() != null ? ex.getMessage() : "Lỗi cấu hình hoặc kết nối dịch vụ AI/Vector DB";
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("error", msg, "message", msg));
    }
}
