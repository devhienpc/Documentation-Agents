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
    public static final String DEFAULT_PROMPT_VERSION = "v3";
    public static final int MAX_TOOL_CALLS = 5;
    public static final int MAX_VERIFY_ROUNDS = 2;
    private static final int MAX_LLM_STEPS = MAX_TOOL_CALLS + MAX_VERIFY_ROUNDS + 3;
    private static final int MAX_TOOL_RESULT_CHARS = 6000;
    public static final String UNVERIFIED_WARNING = "Cảnh báo: trích dẫn chưa xác minh";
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
            @JsonProperty("found") boolean found,
            @JsonProperty("warning") String warning,
            @JsonProperty("promptVersion") String promptVersion,
            @JsonProperty("model") String model,
            @JsonProperty("toolCallsCount") int toolCallsCount,
            @JsonProperty("unverifiedCitationsRemoved") int unverifiedCitationsRemoved,
            @JsonProperty("tokensUsed") int tokensUsed
    ) {
        public ChatResponse(String answer, List<Citation> citations, boolean found, String warning,
                            String promptVersion, String model, int toolCallsCount,
                            int unverifiedCitationsRemoved) {
            this(answer, citations, found, warning, promptVersion, model, toolCallsCount,
                    unverifiedCitationsRemoved, 0);
        }

        public ChatResponse(String answer, List<Citation> citations, boolean found) {
            this(answer, citations, found, null, null, null, 0, 0, 0);
        }
    }

    private static final class TokenCounter {
        private int total;

        void add(LLMClient.ChatResult result) {
            if (result != null && result.usageMetadata() != null) {
                total += result.usageMetadata().totalTokens();
            }
        }
    }

    private final ChatToolsService toolsService;
    private final CitationVerifier citationVerifier;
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
            ObjectMapper objectMapper,
            ChatToolsService toolsService,
            CitationVerifier citationVerifier
    ) {
        this.toolsService = toolsService != null
                ? toolsService : new ChatToolsService(docSearchService, documentSource, sourceFileRepository);
        this.citationVerifier = citationVerifier != null ? citationVerifier : new CitationVerifier(sourceFileRepository);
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
        this(llmClient, docSearchService, null, sourceFileRepository, null, null, objectMapper, null, null);
    }

    public String getModelName() {
        return llmClient.modelName();
    }

    public String getPromptVersion() {
        return DEFAULT_PROMPT_VERSION;
    }

    public ChatResponse ask(Long projectId, String question) {
        String commitSha = resolveCommitSha(projectId, null);
        return ask(projectId, null, commitSha, question);
    }

    /** Mặc định dùng prompt v3. */
    public ChatResponse ask(Long projectId, String repoUrl, String commitSha, String question) {
        return ask(projectId, repoUrl, commitSha, question, DEFAULT_PROMPT_VERSION);
    }

    public static String normalizePromptVersion(String promptVersion) {
        if (promptVersion == null || promptVersion.isBlank()) {
            return DEFAULT_PROMPT_VERSION;
        }
        String v = promptVersion.trim().toLowerCase();
        if (!v.equals("v1") && !v.equals("v2") && !v.equals("v3")) {
            throw new IllegalArgumentException("promptVersion chỉ hỗ trợ 'v1', 'v2' hoặc 'v3'");
        }
        return v;
    }

    public ChatResponse ask(Long projectId, String repoUrl, String commitSha, String question, String promptVersion) {
        String version = normalizePromptVersion(promptVersion);
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("Câu hỏi không được để trống");
        }
        if (version.equals("v1")) {
            ChatResponse r = askV1(projectId, repoUrl, commitSha, question);
            return new ChatResponse(r.answer(), r.citations(), r.found(), r.warning(),
                    "v1", llmClient.modelName(), r.toolCallsCount(), r.unverifiedCitationsRemoved(), r.tokensUsed());
        }
        return askWithTools(projectId, resolveCommitSha(projectId, commitSha), question.trim(), version);
    }

    // ====================== Chat V2/V3: vòng lặp tool + tự kiểm tra trích dẫn ======================

    private record FinalAnswer(String answer, List<Citation> citations, boolean found) {}

    private ChatResponse askWithTools(Long projectId, String commitSha, String question, String version) {
        if (indexingService != null && documentSource != null) {
            try {
                if (retrieveDocs(projectId, commitSha, question).isEmpty()
                        && !documentSource.loadDocuments(projectId, commitSha).isEmpty()) {
                    log.info("Chat {}: projectId={} (commit={}) chưa có vector trong Qdrant, tự động lập chỉ mục.",
                            version, projectId, commitSha);
                    indexingService.indexProject(projectId, commitSha);
                }
            } catch (Exception e) {
                log.debug("Bỏ qua kiểm tra auto-index trong Chat {}: {}", version, e.getMessage());
            }
        }
        String systemPrompt = readPromptFile("prompts/" + version + ".md");
        StringBuilder convo = new StringBuilder();
        convo.append("THÔNG TIN PHIÊN: project_id=").append(projectId).append(", commit_sha=").append(commitSha).append("\n");
        convo.append("CÂU HỎI CỦA NGƯỜI DÙNG:\n").append(question).append("\n\n");
        convo.append("Mỗi lượt chỉ trả về MỘT JSON: hoặc lệnh gọi công cụ {\"tool\": \"...\", \"args\": {...}} ")
                .append("hoặc JSON kết quả cuối cùng {\"answer\", \"citations\", \"found\"}. Tối đa ")
                .append(MAX_TOOL_CALLS).append(" lượt gọi công cụ.\n");

        int toolCalls = 0;
        int verifyRounds = 0;
        int consecutiveBadOutput = 0;
        TokenCounter tokenCounter = new TokenCounter();
        FinalAnswer lastFinal = null;

        for (int step = 0; step < MAX_LLM_STEPS; step++) {
            LLMClient.ChatResult chatResult = llmClient.chatWithUsage(systemPrompt, convo.toString());
            tokenCounter.add(chatResult);
            String raw = chatResult.text();
            JsonNode node;
            try {
                node = parseJsonNode(raw);
            } catch (Exception e) {
                consecutiveBadOutput++;
                if (consecutiveBadOutput >= 2) {
                    throw LLMException.badOutput(
                            "Dịch vụ AI trả về sai định dạng JSON sau khi đã thử lại. Vui lòng thử lại.", e
                    );
                }
                convo.append("\n[HỆ THỐNG] Phản hồi trước không phải JSON hợp lệ. Chỉ trả về DUY NHẤT một JSON hợp lệ.\n");
                continue;
            }

            if (node.has("tool")) {
                consecutiveBadOutput = 0;
                if (toolCalls >= MAX_TOOL_CALLS) {
                    convo.append("\n[HỆ THỐNG] Đã dùng hết ").append(MAX_TOOL_CALLS)
                            .append(" lượt gọi công cụ. KHÔNG gọi thêm. Hãy trả JSON kết quả cuối cùng ngay.\n");
                    continue;
                }
                toolCalls++;
                String tool = node.path("tool").asText("");
                String result = toolsService.chayCongCu(projectId, commitSha, tool, node.path("args"));
                if (result.length() > MAX_TOOL_RESULT_CHARS) {
                    result = result.substring(0, MAX_TOOL_RESULT_CHARS) + "\n...(đã cắt bớt)";
                }
                convo.append("\n[LƯỢT GỌI CÔNG CỤ ").append(toolCalls).append('/').append(MAX_TOOL_CALLS).append("] ")
                        .append(tool).append(' ').append(node.path("args")).append("\n[KẾT QUẢ]\n")
                        .append(result).append('\n');
                continue;
            }

            if (!node.has("answer") || !node.has("found")) {
                consecutiveBadOutput++;
                if (consecutiveBadOutput >= 2) {
                    throw LLMException.badOutput(
                            "Dịch vụ AI trả về JSON thiếu trường bắt buộc (answer/found) sau khi đã thử lại.", null
                    );
                }
                convo.append("\n[HỆ THỐNG] JSON thiếu trường answer/found. Trả về đúng định dạng quy định.\n");
                continue;
            }

            consecutiveBadOutput = 0;
            FinalAnswer fa = readFinalAnswer(node);
            if (!fa.found()) {
                return chatResponse(NOT_FOUND_MSG, List.of(), false, null, toolCalls, 0, version, tokenCounter);
            }
            if (fa.answer().isBlank() || looksLikeEmbeddedToolCall(fa.answer())) {
                convo.append("\n[HỆ THỐNG] Trường answer rỗng hoặc chứa lệnh gọi tool. Hãy viết lại câu trả lời.\n");
                continue;
            }
            lastFinal = fa;

            CitationVerifier.Report report = citationVerifier.verifyAll(projectId, commitSha, fa.citations());
            boolean noCitation = fa.citations().isEmpty();
            if (report.invalid().isEmpty() && !noCitation) {
                String enriched = ensureInlineCitationInAnswer(fa.answer(), fa.citations());
                return chatResponse(enriched, fa.citations(), true, null, toolCalls, 0, version, tokenCounter);
            }
            if (verifyRounds < MAX_VERIFY_ROUNDS) {
                verifyRounds++;
                convo.append("\n[KIỂM CHỨNG TRÍCH DẪN - vòng ").append(verifyRounds).append('/').append(MAX_VERIFY_ROUNDS).append("]\n");
                if (noCitation) {
                    convo.append("- found=true nhưng không có citation nào. Hãy đọc lại code và cung cấp citation hợp lệ.\n");
                }
                for (CitationVerifier.Result r : report.invalid()) {
                    Citation c = r.citation();
                    convo.append("- ").append(c == null ? "?" : c.filePath() + ":" + c.startLine() + "-" + c.endLine())
                            .append(" SAI: ").append(r.reason()).append('\n');
                }
                convo.append("Hãy gọi công cụ doc_lai_dong_code_goc để đọc lại đúng file/dòng rồi viết lại JSON kết quả với citation chính xác.");
                if (toolCalls >= MAX_TOOL_CALLS) {
                    convo.append(" (Đã hết lượt gọi công cụ: hãy sửa dựa trên tổng số dòng nêu trên và nội dung đã đọc.)");
                }
                convo.append('\n');
                continue;
            }
            return dropUnverified(fa, report, toolCalls, version, tokenCounter);
        }

        if (lastFinal != null) {
            return dropUnverified(lastFinal, citationVerifier.verifyAll(projectId, commitSha, lastFinal.citations()),
                    toolCalls, version, tokenCounter);
        }
        // Không có câu trả lời cuối hợp lệ: tuyệt đối không lộ JSON tool thô
        return chatResponse(NOT_FOUND_MSG, List.of(), false, UNVERIFIED_WARNING, toolCalls, 0, version, tokenCounter);
    }

    private ChatResponse dropUnverified(FinalAnswer fa, CitationVerifier.Report report, int toolCalls,
                                        String version, TokenCounter tokenCounter) {
        String answer = fa.answer();
        for (CitationVerifier.Result r : report.invalid()) {
            Citation c = r.citation();
            if (c != null) {
                answer = answer.replace("[" + c.filePath() + ":" + c.startLine() + "-" + c.endLine() + "]", "").trim();
            }
        }
        return chatResponse(answer, report.validCitations(), true, UNVERIFIED_WARNING, toolCalls,
                report.invalid().size(), version, tokenCounter);
    }

    private ChatResponse chatResponse(String answer, List<Citation> citations, boolean found, String warning,
                                      int toolCalls, int removed, String version, TokenCounter tokenCounter) {
        if (!found) {
            return new ChatResponse(NOT_FOUND_MSG, List.of(), false, warning, version,
                    llmClient.modelName(), toolCalls, removed, tokenCounter.total);
        }
        return new ChatResponse(answer, List.copyOf(citations), true, warning, version,
                llmClient.modelName(), toolCalls, removed, tokenCounter.total);
    }

    private FinalAnswer readFinalAnswer(JsonNode node) {
        boolean found = node.path("found").asBoolean(false);
        String answer = node.path("answer").asText("").trim();
        Map<String, Citation> map = new LinkedHashMap<>();
        if (node.path("citations").isArray()) {
            for (JsonNode c : node.get("citations")) {
                Citation parsed = null;
                if (c.isTextual()) {
                    parsed = parseCitationString(c.asText());
                } else if (c.isObject()) {
                    parsed = new Citation(normalizeCitationPath(c.path("file_path").asText("")),
                            c.path("start_line").asInt(0), c.path("end_line").asInt(0));
                }
                if (parsed != null && !parsed.filePath().isBlank()) {
                    map.putIfAbsent(parsed.filePath() + ":" + parsed.startLine() + "-" + parsed.endLine(), parsed);
                }
            }
        }
        for (Citation inline : extractInlineCitations(answer)) {
            map.putIfAbsent(inline.filePath() + ":" + inline.startLine() + "-" + inline.endLine(), inline);
        }
        return new FinalAnswer(answer, new ArrayList<>(map.values()), found);
    }

    private static final Pattern CITATION_STRING = Pattern.compile("^\\s*\\[?(.+?):(\\d+)(?:-(\\d+))?]?\\s*$");

    private Citation parseCitationString(String s) {
        Matcher m = CITATION_STRING.matcher(s == null ? "" : s);
        if (!m.matches()) {
            return null;
        }
        int start = Integer.parseInt(m.group(2));
        int end = m.group(3) != null ? Integer.parseInt(m.group(3)) : start;
        return new Citation(normalizeCitationPath(m.group(1)), start, end);
    }

    /**
     * Luồng Chat v1:
     * Câu hỏi -> truy xuất ngữ cảnh tài liệu + node mã nguồn -> đưa vào prompt v1 -> ép trả JSON { answer, citations, found }.
     */
    ChatResponse askV1(Long projectId, String repoUrl, String commitSha, String question) {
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
        TokenCounter tokenCounter = new TokenCounter();
        LLMClient.ChatResult chatResult = llmClient.chatWithUsage(systemPrompt, userPrompt);
        tokenCounter.add(chatResult);
        ChatResponse parsed = parseAndRepairJson(chatResult.text(), userPrompt, tokenCounter);
        return new ChatResponse(parsed.answer(), parsed.citations(), parsed.found(), parsed.warning(),
                "v1", llmClient.modelName(), parsed.toolCallsCount(),
                parsed.unverifiedCitationsRemoved(), tokenCounter.total);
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
        return parseAndRepairJson(raw, originalUserPrompt, new TokenCounter());
    }

    private ChatResponse parseAndRepairJson(String raw, String originalUserPrompt, TokenCounter tokenCounter) {
        String current = raw;
        Exception lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                JsonNode node = parseJsonNode(current);
                if (node.has("tool")) {
                    throw new ToolCallRejectedException("Model trả về lệnh gọi tool thay vì câu trả lời cuối cùng");
                }
                if (!node.has("answer") || !node.has("found")) {
                    throw new IllegalStateException("Thiếu trường answer hoặc found");
                }
                boolean found = node.get("found").asBoolean(false);
                if (!found) {
                    return new ChatResponse(NOT_FOUND_MSG, List.of(), false);
                }

                String answer = node.get("answer").asText("").trim();
                if (answer.isBlank()) {
                    throw new IllegalStateException("Trường answer rỗng");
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
            } catch (LLMException llmEx) {
                throw llmEx;
            } catch (ToolCallRejectedException te) {
                lastError = te;
                if (attempt == 0) {
                    LLMClient.ChatResult repaired = llmClient.chatWithUsage(
                            "KHÔNG ĐƯỢC gọi tool (cấm trả về trường \"tool\"). Chỉ trả về DUY NHẤT JSON hợp lệ theo mẫu {\"answer\":\"Giải thích tiếng Việt kèm [file_path:start_line-end_line]\",\"citations\":[{\"file_path\":\"...\",\"start_line\":1,\"end_line\":2}],\"found\":true} hoặc {\"answer\":\"Không tìm thấy chức năng này trong mã nguồn dự án\",\"citations\":[],\"found\":false}.",
                            originalUserPrompt != null && !originalUserPrompt.isBlank()
                                    ? originalUserPrompt
                                    : "Hãy trả lời trực tiếp câu hỏi theo đúng mẫu JSON quy định, không gọi tool."
                    );
                    tokenCounter.add(repaired);
                    current = repaired.text();
                }
            } catch (Exception e) {
                lastError = e;
                if (attempt == 0) {
                    LLMClient.ChatResult repaired = llmClient.chatWithUsage(
                            "Chỉ trả về duy nhất JSON hợp lệ theo mẫu {\"answer\":\"...\",\"citations\":[{\"file_path\":\"...\",\"start_line\":1,\"end_line\":2}],\"found\":true}",
                            "Chuỗi sau bị sai định dạng JSON. Hãy chuyển thành JSON hợp lệ theo mẫu {\"answer\":..., \"citations\":..., \"found\":...} (không trả về trường \"tool\"):\n" + current
                    );
                    tokenCounter.add(repaired);
                    current = repaired.text();
                }
            }
        }
        throw LLMException.badOutput(
                "Dịch vụ AI trả về sai định dạng JSON sau khi đã thử lại. Vui lòng thử lại.", lastError
        );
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
