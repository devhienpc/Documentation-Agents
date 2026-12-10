package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.search.DocHit;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import com.example.docsportal.search.IndexingService;
import com.example.docsportal.search.NodeHit;
import com.example.docsportal.search.NodeRef;
import com.example.docsportal.search.SearchFacade;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ChatAgentService {

    private static final Logger log = LoggerFactory.getLogger(ChatAgentService.class);

    public static final String PROMPT_VERSION = "v1";
    public static final String PROMPT_PATH = "prompts/v1.md";
    public static final String NOT_FOUND_MSG = "Không tìm thấy chức năng này trong mã nguồn dự án";
    private static final String DEFAULT_COMMIT_SHA = "a1b2c3d4e5f678901234567890abcdef12345678";
    private static final int TOP_K_CONTEXT = 8;
    private static final Pattern INLINE_CITATION_PATTERN =
            Pattern.compile("\\[([A-Za-z0-9_./\\\\-]+\\.[A-Za-z0-9]+):(\\d+)(?:-(\\d+))?]");
    private static final Pattern CODE_TOKEN_PATTERN =
            Pattern.compile("[A-Za-z_][A-Za-z0-9_./-]{2,}");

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
    private final SearchFacade searchFacade;
    private final SourceFileRepository sourceFileRepository;
    private final DocumentSource documentSource;
    private final IndexingService indexingService;
    private final ObjectMapper objectMapper;

    @Autowired
    public ChatAgentService(
            LLMClient llmClient,
            DocSearchService docSearchService,
            SearchFacade searchFacade,
            SourceFileRepository sourceFileRepository,
            DocumentSource documentSource,
            IndexingService indexingService,
            ObjectMapper objectMapper
    ) {
        this.llmClient = llmClient;
        this.docSearchService = docSearchService;
        this.searchFacade = searchFacade;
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
        this(llmClient, docSearchService, null, sourceFileRepository, null, null, objectMapper);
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
     * Luồng Chat v1:
     * Câu hỏi -> truy xuất ngữ cảnh tài liệu + node mã nguồn -> đưa vào prompt v1 -> ép trả JSON { answer, citations, found }.
     */
    public ChatResponse ask(Long projectId, String repoUrl, String commitSha, String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("Câu hỏi không được để trống");
        }
        String cleanQuestion = question.trim();
        String effectiveCommit = resolveCommitSha(projectId, commitSha);

        // 1. Tìm kiếm ngữ cảnh từ module Search (tự động lập chỉ mục 1 lần nếu dự án có trong MySQL nhưng Qdrant đang trống)
        List<DocSearchService.DocSearchResult> searchResults = retrieveDocs(projectId, effectiveCommit, cleanQuestion);

        if ((searchResults == null || searchResults.isEmpty())
                && indexingService != null
                && documentSource != null
                && !documentSource.loadDocuments(projectId, effectiveCommit).isEmpty()) {
            log.info("Dự án projectId={} (commit={}) chưa có vector trong Qdrant, tự động lập chỉ mục trước khi hỏi đáp.",
                    projectId, effectiveCommit);
            indexingService.indexProject(projectId, effectiveCommit);
            searchResults = retrieveDocs(projectId, effectiveCommit, cleanQuestion);
        }

        List<NodeHit> directNodeHits = findDirectCodeNodes(projectId, effectiveCommit, cleanQuestion);

        if ((searchResults == null || searchResults.isEmpty()) && directNodeHits.isEmpty()) {
            return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
        }

        // 2. Đưa kết quả tìm kiếm kèm vị trí [file_path:start_line-end_line] vào prompt v1
        String systemPrompt = readPromptFile(PROMPT_PATH);
        String userPrompt = buildUserPrompt(cleanQuestion, searchResults != null ? searchResults : List.of(), directNodeHits);

        // 3. Gọi LLM, chặn trường hợp model trả nhầm lệnh gọi tool và chuẩn hóa JSON + citations
        String rawResponse = llmClient.chat(systemPrompt, userPrompt);
        return parseAndRepairJson(rawResponse, userPrompt);
    }

    private List<DocSearchService.DocSearchResult> retrieveDocs(Long projectId, String commitSha, String question) {
        if (searchFacade != null) {
            List<DocHit> hits = searchFacade.searchDocs(projectId, commitSha, question, TOP_K_CONTEXT);
            List<DocSearchService.DocSearchResult> mapped = new ArrayList<>(hits.size());
            for (DocHit h : hits) {
                List<String> nodeIds = h.sourceNodes().stream().map(NodeRef::nodeId).toList();
                List<DocSearchService.NodeSummary> summaries = h.sourceNodes().stream()
                        .map(n -> new DocSearchService.NodeSummary(
                                n.nodeId(), n.name(), n.filePath(), n.startLine(), n.endLine()
                        ))
                        .toList();
                mapped.add(new DocSearchService.DocSearchResult(
                        h.chunkId(),
                        h.docId(),
                        h.docTitle(),
                        h.specKey(),
                        h.text(),
                        h.score(),
                        nodeIds,
                        summaries
                ));
            }
            return mapped;
        }
        return docSearchService.timTrongTaiLieu(projectId, commitSha, question, TOP_K_CONTEXT);
    }

    private List<NodeHit> findDirectCodeNodes(Long projectId, String commitSha, String question) {
        if (searchFacade == null) {
            return List.of();
        }
        Map<String, NodeHit> matched = new LinkedHashMap<>();
        Matcher m = CODE_TOKEN_PATTERN.matcher(question);
        while (m.find() && matched.size() < 6) {
            String token = m.group();
            for (NodeHit hit : searchFacade.findNodes(projectId, commitSha, token, null, 3)) {
                matched.putIfAbsent(hit.node().nodeId(), hit);
            }
            if (token.contains(".") || token.contains("/")) {
                for (NodeHit hit : searchFacade.findNodesByFile(projectId, commitSha, token, 3)) {
                    matched.putIfAbsent(hit.node().nodeId(), hit);
                }
            }
        }
        return new ArrayList<>(matched.values());
    }

    private String buildUserPrompt(
            String question,
            List<DocSearchService.DocSearchResult> results,
            List<NodeHit> directNodes
    ) {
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
                sb.append("nodes_liên_quan (dùng nguyên vẹn chuỗi citation bên dưới để trích dẫn):\n");
                for (DocSearchService.NodeSummary n : r.nodes()) {
                    sb.append(String.format("  - name=%s, citation=[%s:%d-%d]%n",
                            n.name(), n.filePath(), n.startLine(), n.endLine()));
                }
            }
            sb.append("\n");
        }

        if (!directNodes.isEmpty()) {
            sb.append("CÁC NODE MÃ NGUỒN KHỚP TRỰC TIẾP TRONG CODE_MAP:\n");
            for (NodeHit hit : directNodes) {
                NodeRef n = hit.node();
                sb.append(String.format("  - name=%s (%s), citation=[%s:%d-%d]%n",
                        n.name(), hit.matchType(), n.filePath(), n.startLine(), n.endLine()));
            }
            sb.append("\n");
        }

        sb.append("Hãy trả lời trực tiếp câu hỏi bằng DUY NHẤT một JSON {\"answer\": \"... [file_path:start_line-end_line]\", \"citations\": [{\"file_path\": \"...\", \"start_line\": 1, \"end_line\": 2}], \"found\": true|false}. Tuyệt đối không trả về JSON gọi tool.");
        return sb.toString();
    }

    ChatResponse parseAndRepairJson(String raw) {
        return parseAndRepairJson(raw, "");
    }

    ChatResponse parseAndRepairJson(String raw, String originalUserPrompt) {
        String current = raw;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                JsonNode node = parseJsonNode(current);
                if (node.has("tool")) {
                    throw new ToolCallRejectedException("Model trả về lệnh gọi tool thay vì câu trả lời cuối cùng");
                }
                if (!node.has("answer") || !node.has("found")) {
                    throw new IllegalArgumentException("Thiếu trường answer hoặc found");
                }
                boolean found = node.get("found").asBoolean(false);
                if (!found) {
                    return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
                }

                String answer = node.get("answer").asText("").trim();
                if (answer.isBlank()) {
                    throw new IllegalArgumentException("Trường answer rỗng");
                }
                // Chặn trường hợp bản sửa JSON nhét chuỗi {"tool": ...} vào bên trong trường answer
                if (looksLikeEmbeddedToolCall(answer)) {
                    throw new ToolCallRejectedException("Trường answer chứa lệnh gọi tool thô");
                }

                Map<String, Citation> citationMap = new LinkedHashMap<>();
                if (node.path("citations").isArray()) {
                    for (JsonNode c : node.get("citations")) {
                        String fp = normalizeCitationPath(c.path("file_path").asText(""));
                        int start = c.path("start_line").asInt(0);
                        int end = c.path("end_line").asInt(0);
                        if (!fp.isBlank() && start > 0 && end >= start) {
                            citationMap.putIfAbsent(fp + ":" + start + "-" + end, new Citation(fp, start, end));
                        }
                    }
                }

                // Trích xuất bổ sung mọi thẻ [file_path:start-end] có mặt trong văn bản answer
                for (Citation inline : extractInlineCitations(answer)) {
                    citationMap.putIfAbsent(
                            inline.filePath() + ":" + inline.startLine() + "-" + inline.endLine(),
                            inline
                    );
                }

                List<Citation> finalCitations = List.copyOf(citationMap.values());
                String enrichedAnswer = ensureInlineCitationInAnswer(answer, finalCitations);
                return new ChatResponse(enrichedAnswer, finalCitations, true);
            } catch (ToolCallRejectedException te) {
                if (attempt == 0) {
                    current = llmClient.chat(
                            "KHÔNG ĐƯỢC gọi tool (cấm trả về trường \"tool\"). Chỉ trả về DUY NHẤT JSON hợp lệ theo mẫu {\"answer\":\"Giải thích tiếng Việt kèm [file_path:start_line-end_line]\",\"citations\":[{\"file_path\":\"...\",\"start_line\":1,\"end_line\":2}],\"found\":true} hoặc {\"answer\":\"Không tìm thấy chức năng này trong mã nguồn dự án\",\"citations\":[],\"found\":false}.",
                            originalUserPrompt != null && !originalUserPrompt.isBlank()
                                    ? originalUserPrompt
                                    : "Hãy trả lời trực tiếp câu hỏi theo đúng mẫu JSON quy định, không gọi tool."
                    );
                }
            } catch (Exception e) {
                if (attempt == 0) {
                    current = llmClient.chat(
                            "Chỉ trả về duy nhất JSON hợp lệ theo mẫu {\"answer\":\"...\",\"citations\":[{\"file_path\":\"...\",\"start_line\":1,\"end_line\":2}],\"found\":true}",
                            "Chuỗi sau bị sai định dạng JSON. Hãy chuyển thành JSON hợp lệ theo mẫu {\"answer\":..., \"citations\":..., \"found\":...} (không trả về trường \"tool\"):\n" + current
                    );
                }
            }
        }
        return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
    }

    private static class ToolCallRejectedException extends RuntimeException {
        ToolCallRejectedException(String message) {
            super(message);
        }
    }

    private boolean looksLikeEmbeddedToolCall(String answer) {
        String trimmed = answer.trim();
        return trimmed.startsWith("{") && trimmed.contains("\"tool\"") && trimmed.contains("\"args\"");
    }

    private List<Citation> extractInlineCitations(String text) {
        List<Citation> list = new ArrayList<>();
        Matcher matcher = INLINE_CITATION_PATTERN.matcher(text);
        while (matcher.find()) {
            String path = normalizeCitationPath(matcher.group(1));
            int start = Integer.parseInt(matcher.group(2));
            int end = matcher.group(3) != null ? Integer.parseInt(matcher.group(3)) : start;
            if (!path.isBlank() && start > 0 && end >= start) {
                list.add(new Citation(path, start, end));
            }
        }
        return list;
    }

    /**
     * Nếu model đã điền mảng {@code citations} nhưng quên gắn thẻ {@code [file:start-end]} ngay trong chuỗi {@code answer},
     * tự động đính kèm thẻ trích dẫn vào cuối {@code answer} để giao diện luôn hiển thị được link bấm mở code.
     */
    private String ensureInlineCitationInAnswer(String answer, List<Citation> citations) {
        if (citations.isEmpty() || INLINE_CITATION_PATTERN.matcher(answer).find()) {
            return answer;
        }
        StringBuilder sb = new StringBuilder(answer);
        if (!answer.endsWith(" ")) {
            sb.append(" ");
        }
        for (int i = 0; i < citations.size(); i++) {
            if (i > 0) {
                sb.append(" ");
            }
            Citation c = citations.get(i);
            sb.append("[").append(c.filePath()).append(":").append(c.startLine()).append("-").append(c.endLine()).append("]");
        }
        return sb.toString();
    }

    private String normalizeCitationPath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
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
