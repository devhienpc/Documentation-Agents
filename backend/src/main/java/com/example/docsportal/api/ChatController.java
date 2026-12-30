package com.example.docsportal.api;

import com.example.docsportal.ai.ChatAgentService;
import com.example.docsportal.ai.LLMException;
import com.example.docsportal.domain.ChatMessageRepository;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
            throw new IllegalArgumentException("question không được để trống");
        }

        // Kiểm tra hợp lệ promptVersion trước khi lưu lịch sử
        String normalizedVersion = ChatAgentService.normalizePromptVersion(request.resolvedPromptVersion());
        String session = resolveSessionId(projectId, user, request.sessionId());

        // Lưu câu hỏi của người dùng TRƯỚC khi gọi mô hình AI để không bị mất nếu LLM lỗi
        persistUserMessage(projectId, user, session, q, normalizedVersion, chatAgentService.getModelName());

        ChatAgentService.ChatResponse res = chatAgentService.ask(
                projectId,
                null,
                request.commitSha(),
                q,
                request.resolvedPromptVersion()
        );

        persistAssistantMessage(projectId, user, session, res);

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

    private String resolveSessionId(long projectId, ChatAccessGuard.CurrentUser user, String sessionId) {
        if (sessionId != null && !sessionId.isBlank()) {
            return sessionId.trim();
        }
        return (user.id() != null ? "user-" + user.id() : "anon") + "-project-" + projectId;
    }

    private void persistUserMessage(long projectId, ChatAccessGuard.CurrentUser user, String session,
                                    String question, String promptVersion, String model) {
        try {
            chatMessageRepository.save(projectId, user.id(), session, "user", question,
                    null, null, promptVersion, model, null);
        } catch (Exception e) {
            // Lỗi lưu lịch sử không được làm hỏng luồng hỏi đáp
            log.warn("Không lưu được tin nhắn user vào lịch sử chat (user_id={}): {}", user.id(), e.getMessage());
        }
    }

    private void persistAssistantMessage(long projectId, ChatAccessGuard.CurrentUser user, String session,
                                         ChatAgentService.ChatResponse res) {
        try {
            chatMessageRepository.save(projectId, user.id(), session, "assistant", res.answer(),
                    objectMapper.writeValueAsString(res.citations()), res.warning(),
                    res.promptVersion(), res.model(), res.toolCallsCount());
        } catch (Exception e) {
            // Lỗi lưu lịch sử không được làm hỏng câu trả lời
            log.warn("Không lưu được tin nhắn assistant vào lịch sử chat (user_id={}): {}", user.id(), e.getMessage());
        }
    }

    @ExceptionHandler(LLMException.class)
    public ResponseEntity<Map<String, Object>> handleLlmException(LLMException ex, HttpServletRequest request) {
        String requestId = resolveRequestId(request);
        log.warn("Lỗi gọi LLM [request_id={}, code={}, status={}]: {}",
                requestId, ex.getErrorCodeName(), ex.getHttpStatus().value(), ex.getMessage());

        Map<String, Object> details = new LinkedHashMap<>();
        if (ex.getRetryAfterSeconds() != null && ex.getRetryAfterSeconds() > 0) {
            details.put("retry_after_seconds", ex.getRetryAfterSeconds());
        }

        Map<String, Object> body = buildErrorBody(
                ex.getHttpStatus(), ex.getErrorCodeName(), ex.getMessage(), requestId, request, details
        );

        ResponseEntity.BodyBuilder builder = ResponseEntity.status(ex.getHttpStatus());
        if (ex.getRetryAfterSeconds() != null && ex.getRetryAfterSeconds() > 0) {
            builder.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()));
        }
        return builder.body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleBadRequest(IllegalArgumentException ex, HttpServletRequest request) {
        String requestId = resolveRequestId(request);
        String msg = ex.getMessage() != null ? ex.getMessage() : "Tham số câu hỏi không hợp lệ";
        Map<String, Object> details = new LinkedHashMap<>();
        if (msg.toLowerCase().contains("question")) {
            details.put("field", "question");
        } else if (msg.toLowerCase().contains("promptversion")) {
            details.put("field", "promptVersion");
        }
        Map<String, Object> body = buildErrorBody(
                HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", msg, requestId, request, details
        );
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleChatStateError(IllegalStateException ex, HttpServletRequest request) {
        String requestId = resolveRequestId(request);
        String msg = ex.getMessage() != null ? ex.getMessage() : "Lỗi cấu hình hoặc kết nối dịch vụ AI/Vector DB";
        log.warn("Lỗi trạng thái Chat [request_id={}]: {}", requestId, msg);
        Map<String, Object> body = buildErrorBody(
                HttpStatus.SERVICE_UNAVAILABLE, "LLM_UNAVAILABLE", msg, requestId, request, Map.of()
        );
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(body);
    }

    private Map<String, Object> buildErrorBody(
            HttpStatus status,
            String code,
            String message,
            String requestId,
            HttpServletRequest request,
            Map<String, Object> details
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("code", code);
        body.put("message", message);
        body.put("request_id", requestId);
        body.put("path", request != null && request.getRequestURI() != null ? request.getRequestURI() : "");
        body.put("details", details == null ? Map.of() : details);
        return body;
    }

    private String resolveRequestId(HttpServletRequest request) {
        if (request != null) {
            String headerId = request.getHeader("X-Request-Id");
            if (headerId != null && !headerId.isBlank()) {
                return headerId.trim();
            }
            Object attrId = request.getAttribute("requestId");
            if (attrId != null && !attrId.toString().isBlank()) {
                return attrId.toString().trim();
            }
        }
        return "req-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
