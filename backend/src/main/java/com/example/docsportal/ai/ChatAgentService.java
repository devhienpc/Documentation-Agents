package com.example.docsportal.ai;

import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class ChatAgentService {

    public static final String NOT_FOUND_MSG = "Không tìm thấy chức năng này trong mã nguồn dự án";

    public record Citation(
            @JsonProperty("file_path") String filePath,
            @JsonProperty("start_line") int startLine,
            @JsonProperty("end_line") int endLine
    ) {}

    public record ChatResponse(
            @JsonProperty("answer") String answer,
            @JsonProperty("citations") List<Citation> citations,
            @JsonProperty("found") boolean found
    ) {}

    private final LLMClient llmClient;
    private final DocSearchService docSearchService;
    private final DocumentSource documentSource;
    private final CodeSourceService codeSourceService;
    private final ObjectMapper objectMapper;

    public ChatAgentService(
            LLMClient llmClient,
            DocSearchService docSearchService,
            DocumentSource documentSource,
            CodeSourceService codeSourceService,
            ObjectMapper objectMapper
    ) {
        this.llmClient = llmClient;
        this.docSearchService = docSearchService;
        this.documentSource = documentSource;
        this.codeSourceService = codeSourceService;
        this.objectMapper = objectMapper;
    }

    public ChatResponse ask(Long projectId, String repoUrl, String commitSha, String question) {
        String systemPrompt = readPromptFile("prompts/v1.md");
        StringBuilder contextLog = new StringBuilder("Câu hỏi: ").append(question).append("\n");

        String lastRaw = "";
        for (int step = 0; step < 5; step++) {
            lastRaw = llmClient.chat(systemPrompt, contextLog.toString());
            try {
                JsonNode node = parseJsonNode(lastRaw);
                String toolName = node.path("tool").asText("");
                if (!toolName.isBlank()) {
                    String toolResult = runTool(projectId, repoUrl, commitSha, toolName, node.path("args"));
                    contextLog.append("\n[Đã gọi tool ").append(toolName).append("]\n")
                              .append(toolResult).append("\n");
                    continue;
                }
            } catch (Exception ignored) {}
            break;
        }

        return parseAndRepairJson(lastRaw);
    }

    private String runTool(Long projectId, String repoUrl, String commitSha, String tool, JsonNode args) throws Exception {
        return switch (tool) {
            case "tim_trong_tai_lieu" -> {
                var hits = docSearchService.timTrongTaiLieu(projectId, commitSha, args.path("cau_hoi").asText(""), 5);
                yield objectMapper.writeValueAsString(hits);
            }
            case "xem_file_lien_ket" -> {
                String nodeId = args.path("node_id").asText("");
                Map<String, CodeMapNode> index = documentSource.loadNodes(projectId, commitSha).stream()
                        .filter(n -> n != null && n.nodeId() != null)
                        .collect(Collectors.toMap(CodeMapNode::nodeId, Function.identity(), (a, b) -> a));

                CodeMapNode current = index.get(nodeId);
                if (current == null) yield "{\"error\": \"Không tìm thấy node_id\"}";

                List<Object> calls = new ArrayList<>();
                if (current.calls() != null) {
                    for (String calleeId : current.calls()) {
                        CodeMapNode callee = index.get(calleeId);
                        if (callee == null) {
                            calls.add(Map.of("node_id", calleeId, "status", "chưa phân tích"));
                        } else {
                            calls.add(Map.of(
                                    "node_id", callee.nodeId(),
                                    "name", callee.name(),
                                    "file_path", callee.filePath(),
                                    "start_line", callee.startLine(),
                                    "end_line", callee.endLine()
                            ));
                        }
                    }
                }
                yield objectMapper.writeValueAsString(Map.of("node", current, "linked_calls", calls));
            }
            case "doc_lai_dong_code_goc" -> {
                String filePath = args.path("file_path").asText("");
                int start = args.path("start_line").asInt(1);
                int end = args.path("end_line").asInt(start + 20);
                String code = readCodeWithFallback(repoUrl, commitSha, filePath, start, end);
                if (code == null) yield "{\"error\": \"Chưa có file mã nguồn: " + filePath + "\"}";

                String[] lines = code.replace("\r\n", "\n").split("\n", -1);
                StringBuilder numbered = new StringBuilder();
                for (int i = 0; i < lines.length; i++) {
                    numbered.append(String.format("%4d | %s%n", start + i, lines[i]));
                }
                yield objectMapper.writeValueAsString(Map.of("file_path", filePath, "code", numbered.toString()));
            }
            default -> "{\"error\": \"Tool không tồn tại\"}";
        };
    }

    private String readCodeWithFallback(String repoUrl, String commitSha, String filePath, int start, int end) {
        try {
            return codeSourceService.readLines(repoUrl, commitSha, filePath, start, end);
        } catch (UnsupportedOperationException e) {
            for (Path base : List.of(Path.of("cache/repos"), Path.of("../cache/repos"))) {
                Path p = base.resolve(filePath).normalize();
                if (Files.exists(p)) {
                    try {
                        String norm = Files.readString(p).replace("\r\n", "\n");
                        List<String> all = List.of(norm.split("\n", -1));
                        int from = Math.max(1, start) - 1;
                        int to = Math.min(all.size(), end);
                        return from < to ? String.join("\n", all.subList(from, to)) : "";
                    } catch (Exception ignored) {}
                }
            }
            return null;
        }
    }

    private ChatResponse parseAndRepairJson(String raw) {
        String current = raw;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                JsonNode node = parseJsonNode(current);
                if (!node.has("answer") || !node.has("found")) {
                    throw new IllegalArgumentException("Thiếu trường answer hoặc found");
                }
                boolean found = node.get("found").asBoolean(false);
                if (!found) {
                    return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
                }
                List<Citation> citations = new ArrayList<>();
                if (node.path("citations").isArray()) {
                    for (JsonNode c : node.get("citations")) {
                        citations.add(new Citation(
                                c.path("file_path").asText(""),
                                c.path("start_line").asInt(0),
                                c.path("end_line").asInt(0)
                        ));
                    }
                }
                return new ChatResponse(node.get("answer").asText(""), citations, true);
            } catch (Exception e) {
                if (attempt == 0) {
                    current = llmClient.chat(
                            "Chỉ trả về duy nhất JSON hợp lệ theo mẫu {\"answer\":\"...\",\"citations\":[{\"file_path\":\"...\",\"start_line\":1,\"end_line\":2}],\"found\":true}",
                            "Sửa chuỗi lỗi JSON sau:\n" + current
                    );
                }
            }
        }
        return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
    }

    private JsonNode parseJsonNode(String raw) throws Exception {
        String s = raw == null ? "" : raw.trim();
        int l = s.indexOf('{'), r = s.lastIndexOf('}');
        if (l >= 0 && r > l) s = s.substring(l, r + 1);
        return objectMapper.readTree(s);
    }

    private String readPromptFile(String pathStr) {
        for (Path p : List.of(Path.of(pathStr), Path.of("..").resolve(pathStr).normalize())) {
            if (Files.exists(p)) {
                try { return Files.readString(p); } catch (Exception ignored) {}
            }
        }
        throw new IllegalStateException("Không tìm thấy " + pathStr);
    }
}