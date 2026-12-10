package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class ChatAgentService {

    private static final Logger log = LoggerFactory.getLogger(ChatAgentService.class);

    public static final String PROMPT_VERSION = "v1";
    public static final String PROMPT_PATH = "prompts/v1.md";
    public static final String NOT_FOUND_MSG = "Không tìm thấy chức năng này trong mã nguồn dự án";
    private static final String DEFAULT_COMMIT_SHA = "a1b2c3d4e5f678901234567890abcdef12345678";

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
    private final SourceFileRepository sourceFileRepository;
    private final DocumentSource documentSource;
    private final IndexingService indexingService;
    private final ObjectMapper objectMapper;

    @Autowired
    public ChatAgentService(
            LLMClient llmClient,
            DocSearchService docSearchService,
            SourceFileRepository sourceFileRepository,
            DocumentSource documentSource,
            IndexingService indexingService,
            ObjectMapper objectMapper
    ) {
        this.llmClient = llmClient;
        this.docSearchService = docSearchService;
        this.sourceFileRepository = sourceFileRepository;
        this.documentSource = documentSource;
        this.indexingService = indexingService;
        this.objectMapper = objectMapper;
    }

    /**
     * Constructor tương thích ngược cho unit test của ChatAgentService.
     */
    public ChatAgentService(
            LLMClient llmClient,
            DocSearchService docSearchService,
            SourceFileRepository sourceFileRepository,
            ObjectMapper objectMapper
    ) {
        this(llmClient, docSearchService, sourceFileRepository, null, null, objectMapper);
    }

    public String getModelName() {
        return llmClient.modelName();
    }

    public String getPromptVersion() {
        return PROMPT_VERSION;
    }

    public ChatResponse ask(Long projectId, String question) {
        String commitSha = resolveCommitSha(projectId, null);
        return ask(projectId, null, commitSha, question);
    }

    /**
     * Luồng Chat v1 (Tuần 3):
     * Câu hỏi -> tìm kiếm cơ bản (DocSearchService) -> đưa kết quả vào prompt v1 -> ép trả JSON { answer, citations, found }.
     */
    public ChatResponse ask(Long projectId, String repoUrl, String commitSha, String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("Câu hỏi không được để trống");
        }
        String effectiveCommit = resolveCommitSha(projectId, commitSha);

        // 1. Tìm kiếm cơ bản từ module Search (nếu dự án có trong MySQL nhưng Qdrant chưa index thì tự index 1 lần)
        List<DocSearchService.DocSearchResult> searchResults =
                docSearchService.timTrongTaiLieu(projectId, effectiveCommit, question.trim(), 5);

        if ((searchResults == null || searchResults.isEmpty())
                && indexingService != null
                && documentSource != null
                && !documentSource.loadDocuments(projectId, effectiveCommit).isEmpty()) {
            log.info("Dự án projectId={} (commit={}) chưa có vector trong Qdrant, tự động lập chỉ mục trước khi hỏi đáp.",
                    projectId, effectiveCommit);
            indexingService.indexProject(projectId, effectiveCommit);
            searchResults = docSearchService.timTrongTaiLieu(projectId, effectiveCommit, question.trim(), 5);
        }

        if (searchResults == null || searchResults.isEmpty()) {
            return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
        }

        // 2. Đưa kết quả tìm kiếm vào prompt v1
        String systemPrompt = readPromptFile(PROMPT_PATH);
        String userPrompt = buildUserPrompt(question.trim(), searchResults);

        // 3. Gọi LLM, parse và xử lý/sửa lỗi nếu model trả sai định dạng JSON
        String rawResponse = llmClient.chat(systemPrompt, userPrompt);
        return parseAndRepairJson(rawResponse);
    }

    private String buildUserPrompt(String question, List<DocSearchService.DocSearchResult> results) {
        StringBuilder sb = new StringBuilder();
        sb.append("CÂU HỎI CỦA NGƯỜI DÙNG:\n").append(question).append("\n\n");
        sb.append("NGỮ CẢNH TÀI LIỆU TÌM ĐƯỢC:\n");

        for (int i = 0; i < results.size(); i++) {
            DocSearchService.DocSearchResult r = results.get(i);
            sb.append("--- Kết quả #").append(i + 1).append(" ---\n");
            sb.append("doc_id: ").append(r.docId()).append(" | title: ").append(r.docTitle()).append("\n");
            sb.append("spec_key: ").append(r.specKey()).append("\n");
            sb.append("nội_dung: ").append(r.text()).append("\n");
            if (r.nodes() != null && !r.nodes().isEmpty()) {
                sb.append("nodes_liên_quan:\n");
                for (DocSearchService.NodeSummary n : r.nodes()) {
                    sb.append(String.format("  - node_id=%s, name=%s, citation=[%s:%d-%d]%n",
                            n.nodeId(), n.name(), n.filePath(), n.startLine(), n.endLine()));
                }
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    ChatResponse parseAndRepairJson(String raw) {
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
                        String fp = c.path("file_path").asText("").trim();
                        int start = c.path("start_line").asInt(0);
                        int end = c.path("end_line").asInt(0);
                        if (!fp.isBlank() && start > 0 && end >= start) {
                            citations.add(new Citation(fp, start, end));
                        }
                    }
                }
                String answer = node.get("answer").asText("").trim();
                if (answer.isBlank()) {
                    throw new IllegalArgumentException("Trường answer rỗng");
                }
                return new ChatResponse(answer, citations, true);
            } catch (Exception e) {
                if (attempt == 0) {
                    current = llmClient.chat(
                            "Chỉ trả về duy nhất JSON hợp lệ theo mẫu {\"answer\":\"...\",\"citations\":[{\"file_path\":\"...\",\"start_line\":1,\"end_line\":2}],\"found\":true}",
                            "Chuỗi sau bị sai định dạng JSON. Hãy sửa lại cho đúng cú pháp JSON và giữ nguyên nội dung:\n" + current
                    );
                }
            }
        }
        return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
    }

    private JsonNode parseJsonNode(String raw) throws Exception {
        String s = raw == null ? "" : raw.trim();
        int l = s.indexOf('{'), r = s.lastIndexOf('}');
        if (l >= 0 && r > l) {
            s = s.substring(l, r + 1);
        }
        return objectMapper.readTree(s);
    }

    private String resolveCommitSha(Long projectId, String commitSha) {
        if (commitSha != null && !commitSha.isBlank()) {
            return commitSha.trim();
        }
        if (projectId != null && documentSource != null) {
            Optional<String> fromProject = documentSource.resolveLatestCommitSha(projectId);
            if (fromProject.isPresent() && !fromProject.get().isBlank()) {
                return fromProject.get().trim();
            }
        }
        if (projectId != null && sourceFileRepository != null) {
            return sourceFileRepository.findLatestCommitShaByProjectId(projectId)
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .orElse(DEFAULT_COMMIT_SHA);
        }
        return DEFAULT_COMMIT_SHA;
    }

    private String readPromptFile(String pathStr) {
        for (Path p : List.of(Path.of(pathStr), Path.of("..").resolve(pathStr).normalize())) {
            if (Files.exists(p)) {
                try {
                    return Files.readString(p);
                } catch (Exception ignored) {}
            }
        }
        throw new IllegalStateException("Không tìm thấy file prompt: " + pathStr);
    }
}
