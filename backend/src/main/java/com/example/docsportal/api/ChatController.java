package com.example.docsportal.api;

import com.example.docsportal.ai.ChatAgentService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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

    private final ChatAgentService chatAgentService;

    public ChatController(ChatAgentService chatAgentService) {
        this.chatAgentService = chatAgentService;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatRequest(
            @JsonProperty("project_id") Long snakeProjectId,
            @JsonProperty("projectId") Long camelProjectId,
            @JsonProperty("question") String question,
            @JsonProperty("message") String message,
            @JsonProperty("commit_sha") String commitSha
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
    }

    public record ChatApiResponse(
            @JsonProperty("answer") String answer,
            @JsonProperty("citations") List<ChatAgentService.Citation> citations,
            @JsonProperty("found") boolean found,
            @JsonProperty("model") String model,
            @JsonProperty("prompt_version") String promptVersion
    ) {}

    @PostMapping("/projects/{id}/chat")
    public ChatApiResponse chatByProject(
            @PathVariable("id") long projectId,
            @RequestBody ChatRequest request
    ) {
        return executeChat(projectId, request);
    }

    /**
     * Hỗ trợ đồng thời endpoint {@code POST /api/chat} mà frontend {@code chatApi.ts} đang gọi.
     */
    @PostMapping("/chat")
    public ChatApiResponse chatFromBody(@RequestBody ChatRequest request) {
        long projectId = request == null ? 1L : request.resolvedProjectId(1L);
        return executeChat(projectId, request);
    }

    private ChatApiResponse executeChat(long projectId, ChatRequest request) {
        String q = request == null ? "" : request.resolvedQuestion();
        if (q.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "question không được để trống");
        }

        ChatAgentService.ChatResponse res = chatAgentService.ask(
                projectId,
                null,
                request.commitSha(),
                q
        );

        return new ChatApiResponse(
                res.answer(),
                res.citations(),
                res.found(),
                chatAgentService.getModelName(),
                chatAgentService.getPromptVersion()
        );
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
