package com.example.docsportal.api;

import com.example.docsportal.ai.ChatAgentService;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/projects")
public class ChatController {

    private final ChatAgentService chatAgentService;

    public ChatController(ChatAgentService chatAgentService) {
        this.chatAgentService = chatAgentService;
    }

    public record ChatRequest(
            @JsonProperty("question") String question,
            @JsonProperty("message") String message,
            @JsonProperty("commit_sha") String commitSha
    ) {
        public String resolvedQuestion() {
            if (question != null && !question.isBlank()) return question.trim();
            if (message != null && !message.isBlank()) return message.trim();
            return "";
        }
    }

    public record ChatApiResponse(
            @JsonProperty("answer") String answer,
            @JsonProperty("citations") List<ChatAgentService.Citation> citations,
            @JsonProperty("found") boolean found,
            @JsonProperty("model") String model,
            @JsonProperty("prompt_version") String promptVersion
    ) {}

    @PostMapping("/{id}/chat")
    public ChatApiResponse chat(
            @PathVariable("id") long projectId,
            @RequestBody ChatRequest request
    ) {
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
}