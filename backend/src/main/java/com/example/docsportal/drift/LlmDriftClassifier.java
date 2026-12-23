package com.example.docsportal.drift;

import com.example.docsportal.ai.LLMClient;
import com.example.docsportal.dto.SpecItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Bộ phân loại Doc-Drift sử dụng {@link LLMClient}, có tiền lọc định dạng,
 * giới hạn kích thước theo ranh giới dòng, chống chèn lệnh và thử lại đúng 1 lần khi JSON sai.
 */
@Service
public class LlmDriftClassifier implements DriftClassifier {

    private static final Logger log = LoggerFactory.getLogger(LlmDriftClassifier.class);

    public static final String DIFF_START = "<<<DIFF_FILE_START>>>";
    public static final String DIFF_END = "<<<DIFF_FILE_END>>>";
    public static final String DOC_START = "<<<DOC_CONTEXT_START>>>";
    public static final String DOC_END = "<<<DOC_CONTEXT_END>>>";

    private final LLMClient llmClient;
    private final ObjectMapper objectMapper;
    private final String promptVersion;
    private final double temperature;
    private final int maxDiffCharsPerFile;
    private final int maxTotalChars;
    private final int maxDocSpecChars;
    private final boolean prefilterEnabled;

    public LlmDriftClassifier(LLMClient llmClient, ObjectMapper objectMapper) {
        this(llmClient, objectMapper, "drift_v2", 0.0, 6000, 20000, 4000, true);
    }

    @Autowired
    public LlmDriftClassifier(
            LLMClient llmClient,
            ObjectMapper objectMapper,
            @Value("${drift.prompt-version:drift_v2}") String promptVersion,
            @Value("${drift.temperature:0.0}") double temperature,
            @Value("${drift.max-diff-chars-per-file:6000}") int maxDiffCharsPerFile,
            @Value("${drift.max-total-chars:20000}") int maxTotalChars,
            @Value("${drift.max-doc-spec-chars:4000}") int maxDocSpecChars,
            @Value("${drift.prefilter.enabled:true}") boolean prefilterEnabled
    ) {
        this.llmClient = llmClient;
        this.objectMapper = objectMapper;
        this.promptVersion = (promptVersion == null || promptVersion.isBlank()) ? "drift_v2" : promptVersion.trim();
        this.temperature = temperature;
        this.maxDiffCharsPerFile = maxDiffCharsPerFile > 0 ? maxDiffCharsPerFile : 6000;
        this.maxTotalChars = maxTotalChars > 0 ? maxTotalChars : 20000;
        this.maxDocSpecChars = maxDocSpecChars > 0 ? maxDocSpecChars : 4000;
        this.prefilterEnabled = prefilterEnabled;
    }

    @Override
    public DriftResult classify(DriftInput input) {
        long startNs = System.nanoTime();
        String modelName = llmClient != null ? llmClient.modelName() : "unknown";
        if (input == null) {
            return invalidResult(modelName, 0L, 0, "DriftInput không được null");
        }

        if (prefilterEnabled) {
            if (input.relatedDocs().isEmpty()) {
                long latencyMs = elapsedMs(startNs);
                log.info("Doc-Drift prefilter [project={}, {}->{}]: relatedDocs rỗng -> no_change",
                        input.projectId(), input.fromCommit(), input.toCommit());
                return new DriftResult(
                        true,
                        DriftStatus.NO_CHANGE,
                        List.of(),
                        "Không có tài liệu liên quan đến các phần mã nguồn bị thay đổi.",
                        promptVersion,
                        modelName,
                        latencyMs,
                        0,
                        null,
                        null,
                        true,
                        null
                );
            }
            if (!input.diffs().isEmpty() && areAllDiffsWhitespaceOnly(input.diffs())) {
                long latencyMs = elapsedMs(startNs);
                log.info("Doc-Drift prefilter [project={}, {}->{}, diffs={}]: chỉ đổi định dạng/khoảng trắng -> minor",
                        input.projectId(), input.fromCommit(), input.toCommit(), input.diffs().size());
                return new DriftResult(
                        true,
                        DriftStatus.MINOR,
                        List.of(),
                        "Thay đổi chỉ về định dạng (khoảng trắng hoặc xuống dòng), không làm thay đổi logic hay tài liệu.",
                        promptVersion,
                        modelName,
                        latencyMs,
                        0,
                        null,
                        null,
                        true,
                        null
                );
            }
        }

        String systemPrompt = loadSystemPrompt();
        String userPrompt = buildUserPrompt(input);
        int inputChars = systemPrompt.length() + userPrompt.length();

        Set<String> validDocIds = input.relatedDocs().stream()
                .map(DocContext::docId)
                .filter(id -> id != null && !id.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        // TODO: LLMClient hiện chỉ có chat(systemPrompt, userMessage), chưa hỗ trợ truyền temperature hoặc trả token count.
        String rawResponse1;
        try {
            rawResponse1 = llmClient.chat(systemPrompt, userPrompt);
        } catch (RuntimeException ex) {
            long latencyMs = elapsedMs(startNs);
            log.warn("Lỗi gọi LLM khi phân loại Doc-Drift [project={}, inputChars={}]: {}",
                    input.projectId(), inputChars, ex.getMessage());
            return invalidResult(modelName, latencyMs, inputChars, "Lỗi gọi LLM: " + ex.getMessage());
        }

        ParseOutcome attempt1 = parseAndValidate(rawResponse1, validDocIds);
        if (attempt1.valid()) {
            long latencyMs = elapsedMs(startNs);
            log.info("Doc-Drift [project={}, diffs={}, docs={}, inputChars={}]: status={}, valid=true",
                    input.projectId(), input.diffs().size(), input.relatedDocs().size(), inputChars, attempt1.status());
            return new DriftResult(
                    true,
                    attempt1.status(),
                    attempt1.affectedDocIds(),
                    attempt1.reason(),
                    promptVersion,
                    modelName,
                    latencyMs,
                    inputChars,
                    null,
                    null,
                    false,
                    null
            );
        }

        // Thử lại đúng 1 lần kèm thông báo lỗi cụ thể
        String retryUserPrompt = userPrompt
                + "\n\n[LỖI ĐỊNH DẠNG LẦN TRƯỚC: " + attempt1.error()
                + ". Hãy trả về DUY NHẤT một đối tượng JSON hợp lệ đúng quy ước, không kèm văn bản thừa.]";
        int totalInputChars = systemPrompt.length() + retryUserPrompt.length();

        String rawResponse2;
        try {
            rawResponse2 = llmClient.chat(systemPrompt, retryUserPrompt);
        } catch (RuntimeException ex) {
            long latencyMs = elapsedMs(startNs);
            return invalidResult(modelName, latencyMs, totalInputChars, "Lỗi gọi LLM khi thử lại: " + ex.getMessage());
        }

        ParseOutcome attempt2 = parseAndValidate(rawResponse2, validDocIds);
        long latencyMs = elapsedMs(startNs);
        if (attempt2.valid()) {
            log.info("Doc-Drift retry thành công [project={}, diffs={}, docs={}, inputChars={}]: status={}",
                    input.projectId(), input.diffs().size(), input.relatedDocs().size(), totalInputChars, attempt2.status());
            return new DriftResult(
                    true,
                    attempt2.status(),
                    attempt2.affectedDocIds(),
                    attempt2.reason(),
                    promptVersion,
                    modelName,
                    latencyMs,
                    totalInputChars,
                    null,
                    null,
                    false,
                    null
            );
        }

        log.warn("Doc-Drift thất bại sau khi thử lại [project={}, inputChars={}]: {}",
                input.projectId(), totalInputChars, attempt2.error());
        return invalidResult(modelName, latencyMs, totalInputChars, attempt2.error());
    }

    /**
     * Dựng nội dung user prompt từ {@link DriftInput} với dấu phân cách an toàn và cắt theo ranh giới dòng.
     */
    public String buildUserPrompt(DriftInput input) {
        StringBuilder sb = new StringBuilder();
        sb.append("Thông tin thay đổi:\n");
        sb.append("- project_id: ").append(escapeDelimiters(nullSafe(input.projectId()))).append("\n");
        sb.append("- from_commit: ").append(escapeDelimiters(nullSafe(input.fromCommit()))).append("\n");
        sb.append("- to_commit: ").append(escapeDelimiters(nullSafe(input.toCommit()))).append("\n");
        sb.append("- temperature: ").append(temperature).append("\n\n");

        if (!input.affectedNodes().isEmpty()) {
            sb.append("Danh sách node bị ảnh hưởng:\n");
            for (ChangedNode node : input.affectedNodes()) {
                sb.append("- ").append(escapeDelimiters(nullSafe(node.name())))
                        .append(" (id=").append(escapeDelimiters(nullSafe(node.nodeId())))
                        .append(", file=").append(escapeDelimiters(nullSafe(node.filePath())))
                        .append(":").append(node.startLine()).append("-").append(node.endLine()).append(")\n");
            }
            sb.append("\n");
        }

        // Chia ngân sách riêng cho DIFF (60%) và TÀI LIỆU (40%) để các file diff dài KHÔNG BAO GIỜ cắt mất phần TÀI LIỆU LIÊN QUAN
        int diffBudget = Math.max(2000, (int) (maxTotalChars * 0.6));
        int docBudget = Math.max(2000, maxTotalChars - diffBudget);

        StringBuilder diffSection = new StringBuilder();
        diffSection.append("=== CÁC TỆP DIFF ===\n");
        for (FileDiff diff : input.diffs()) {
            String safePath = nullSafe(diff.filePath());
            if (isLockFile(safePath)) {
                diffSection.append(DIFF_START).append("\n");
                diffSection.append("file_path: ").append(escapeDelimiters(safePath)).append("\n");
                diffSection.append("truncated: true\n");
                diffSection.append("[ĐÃ BỎ QUA CHI TIẾT: tệp lock tự sinh không chứa logic nghiệp vụ]\n");
                diffSection.append(DIFF_END).append("\n\n");
                continue;
            }
            String escapedPatch = escapeDelimiters(nullSafe(diff.patch()));
            TruncatedText truncatedPatch = truncateAtLineBoundary(escapedPatch, maxDiffCharsPerFile);
            boolean isTruncated = diff.truncated() || truncatedPatch.truncated();

            diffSection.append(DIFF_START).append("\n");
            diffSection.append("file_path: ").append(escapeDelimiters(safePath)).append("\n");
            diffSection.append("truncated: ").append(isTruncated).append("\n");
            if (isTruncated) {
                diffSection.append("[ĐÃ LƯỢC BỚT: nội dung diff tệp '")
                        .append(escapeDelimiters(safePath))
                        .append("' bị cắt do vượt giới hạn hoặc đánh dấu truncated từ đầu vào]\n");
            }
            diffSection.append("---\n");
            diffSection.append(truncatedPatch.text());
            if (!truncatedPatch.text().endsWith("\n") && !truncatedPatch.text().isEmpty()) {
                diffSection.append("\n");
            }
            diffSection.append(DIFF_END).append("\n\n");
        }
        String diffText = diffSection.toString();
        if (diffText.length() > diffBudget) {
            String suffix = "\n[ĐÃ LƯỢC BỚT DIFF: phần diff vượt quá ngân sách " + diffBudget + " ký tự]\n\n";
            diffText = truncateAtLineBoundary(diffText, Math.max(0, diffBudget - suffix.length())).text() + suffix;
        }
        sb.append(diffText);

        StringBuilder docSection = new StringBuilder();
        docSection.append("=== TÀI LIỆU LIÊN QUAN ===\n");
        for (DocContext doc : input.relatedDocs()) {
            docSection.append(DOC_START).append("\n");
            docSection.append("doc_id: ").append(escapeDelimiters(nullSafe(doc.docId()))).append("\n");
            docSection.append("title: ").append(escapeDelimiters(nullSafe(doc.title()))).append("\n");
            docSection.append("path: ").append(escapeDelimiters(nullSafe(doc.path()))).append("\n");
            docSection.append("source_node_ids: ").append(escapeDelimiters(String.join(", ", doc.sourceNodeIds()))).append("\n");

            StringBuilder specBuilder = new StringBuilder();
            for (SpecItem spec : doc.specs()) {
                specBuilder.append("- ")
                        .append(escapeDelimiters(nullSafe(spec.key())))
                        .append(": ")
                        .append(escapeDelimiters(nullSafe(spec.value())))
                        .append("\n");
            }
            TruncatedText truncatedSpecs = truncateAtLineBoundary(specBuilder.toString(), maxDocSpecChars);
            if (truncatedSpecs.truncated()) {
                docSection.append("[ĐÃ LƯỢC BỚT: specs của tài liệu '")
                        .append(escapeDelimiters(nullSafe(doc.docId())))
                        .append("' bị cắt do vượt giới hạn ").append(maxDocSpecChars).append(" ký tự]\n");
            }
            docSection.append("specs:\n").append(truncatedSpecs.text());
            if (!truncatedSpecs.text().endsWith("\n") && !truncatedSpecs.text().isEmpty()) {
                docSection.append("\n");
            }
            docSection.append(DOC_END).append("\n\n");
        }
        String docText = docSection.toString();
        if (docText.length() > docBudget) {
            String suffix = "\n[ĐÃ LƯỢC BỚT TÀI LIỆU: vượt quá ngân sách " + docBudget + " ký tự]\n";
            docText = truncateAtLineBoundary(docText, Math.max(0, docBudget - suffix.length())).text() + suffix;
        }
        sb.append(docText);

        String rawPrompt = sb.toString();
        if (rawPrompt.length() <= maxTotalChars) {
            return rawPrompt;
        }
        String suffix = "\n[ĐÃ LƯỢC BỚT TỔNG THỂ: ngữ cảnh bị cắt do vượt giới hạn " + maxTotalChars + " ký tự]";
        int budget = Math.max(0, maxTotalChars - suffix.length());
        TruncatedText totalTruncated = truncateAtLineBoundary(rawPrompt, budget);
        return totalTruncated.text() + suffix;
    }

    private static boolean isLockFile(String filePath) {
        String lower = filePath.replace('\\', '/').toLowerCase(java.util.Locale.ROOT);
        int slash = lower.lastIndexOf('/');
        String name = slash >= 0 ? lower.substring(slash + 1) : lower;
        return name.equals("package-lock.json")
                || name.equals("yarn.lock")
                || name.equals("pnpm-lock.yaml")
                || name.equals("composer.lock")
                || name.equals("cargo.lock")
                || name.equals("poetry.lock")
                || name.equals("gemfile.lock");
    }

    static boolean areAllDiffsWhitespaceOnly(List<FileDiff> diffs) {
        if (diffs == null || diffs.isEmpty()) {
            return false;
        }
        for (FileDiff diff : diffs) {
            if (diff == null || diff.truncated()) {
                return false;
            }
            if (!isWhitespaceOnlyPatch(diff.patch())) {
                return false;
            }
        }
        return true;
    }

    static boolean isWhitespaceOnlyPatch(String patch) {
        if (patch == null || patch.isBlank()) {
            return true;
        }
        StringBuilder added = new StringBuilder();
        StringBuilder removed = new StringBuilder();
        String[] lines = patch.split("\\r?\\n");
        for (String line : lines) {
            if (line.startsWith("+++") || line.startsWith("---")) {
                continue;
            }
            if (line.startsWith("+")) {
                added.append(line.substring(1).replaceAll("\\s+", ""));
            } else if (line.startsWith("-")) {
                removed.append(line.substring(1).replaceAll("\\s+", ""));
            }
        }
        return added.toString().equals(removed.toString());
    }

    static String escapeDelimiters(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return text.replace("<<<", "< < <").replace(">>>", "> > >");
    }

    static TruncatedText truncateAtLineBoundary(String text, int maxChars) {
        if (text == null || text.isEmpty()) {
            return new TruncatedText("", false);
        }
        if (maxChars <= 0) {
            return new TruncatedText("", true);
        }
        if (text.length() <= maxChars) {
            return new TruncatedText(text, false);
        }
        int lastNewline = text.lastIndexOf('\n', maxChars);
        if (lastNewline <= 0) {
            // Không cắt giữa dòng: nếu dòng đầu tiên đã vượt quá maxChars thì trả rỗng và đánh dấu truncated
            return new TruncatedText("", true);
        }
        return new TruncatedText(text.substring(0, lastNewline), true);
    }

    record TruncatedText(String text, boolean truncated) {
    }

    private record ParseOutcome(
            boolean valid,
            DriftStatus status,
            List<String> affectedDocIds,
            String reason,
            String error
    ) {
    }

    ParseOutcome parseAndValidate(String rawResponse, Set<String> validDocIds) {
        if (rawResponse == null || rawResponse.isBlank()) {
            return new ParseOutcome(false, null, List.of(), null, "Phản hồi từ LLM rỗng");
        }
        String cleaned = stripCodeFenceAndOuterText(rawResponse);
        JsonNode root;
        try {
            root = objectMapper.readTree(cleaned);
        } catch (Exception e) {
            return new ParseOutcome(false, null, List.of(), null, "JSON không hợp lệ: " + e.getMessage());
        }
        if (root == null || !root.isObject()) {
            return new ParseOutcome(false, null, List.of(), null, "Đầu ra phải là một đối tượng JSON");
        }

        JsonNode statusNode = root.get("drift_status");
        if (statusNode == null || !statusNode.isTextual()) {
            return new ParseOutcome(false, null, List.of(), null, "Thiếu hoặc sai kiểu trường drift_status");
        }
        DriftStatus status = DriftStatus.fromJson(statusNode.asText());
        if (status == null) {
            return new ParseOutcome(false, null, List.of(), null,
                    "Giá trị drift_status không hợp lệ: '" + statusNode.asText() + "'");
        }

        JsonNode reasonNode = root.get("reason");
        if (reasonNode == null || !reasonNode.isTextual() || reasonNode.asText().isBlank()) {
            return new ParseOutcome(false, null, List.of(), null, "Trường reason không được rỗng");
        }
        String reason = reasonNode.asText().trim();

        JsonNode idsNode = root.get("affected_doc_ids");
        if (idsNode == null || !idsNode.isArray()) {
            return new ParseOutcome(false, null, List.of(), null, "Trường affected_doc_ids phải là mảng");
        }

        List<String> filteredIds = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode item : idsNode) {
            if (!item.isTextual()) {
                return new ParseOutcome(false, null, List.of(), null, "Phần tử trong affected_doc_ids phải là chuỗi");
            }
            String docId = item.asText().trim();
            if (docId.isEmpty()) {
                continue;
            }
            if (!validDocIds.contains(docId)) {
                log.warn("Loại bỏ doc_id lạ '{}' khỏi affected_doc_ids vì không thuộc relatedDocs", docId);
                continue;
            }
            if (seen.add(docId)) {
                filteredIds.add(docId);
            }
        }

        if ((status == DriftStatus.MINOR || status == DriftStatus.NO_CHANGE) && !filteredIds.isEmpty()) {
            log.warn("Chuẩn hóa affected_doc_ids về rỗng vì drift_status={}", status.jsonValue());
            filteredIds = List.of();
        }
        if (status == DriftStatus.MAJOR_DRIFT && filteredIds.isEmpty()) {
            return new ParseOutcome(false, null, List.of(), null,
                    "drift_status là major_drift nhưng affected_doc_ids rỗng hoặc không chứa doc_id hợp lệ");
        }

        return new ParseOutcome(true, status, List.copyOf(filteredIds), reason, null);
    }

    static String stripCodeFenceAndOuterText(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline >= 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            int lastFence = trimmed.lastIndexOf("```");
            if (lastFence >= 0) {
                trimmed = trimmed.substring(0, lastFence);
            }
            trimmed = trimmed.trim();
        }
        int firstBrace = trimmed.indexOf('{');
        int lastBrace = trimmed.lastIndexOf('}');
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1).trim();
        }
        return trimmed;
    }

    private String loadSystemPrompt() {
        List<Path> candidates = List.of(
                Path.of("prompts", promptVersion + ".md"),
                Path.of("..", "prompts", promptVersion + ".md")
        );
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                try {
                    return Files.readString(p, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new IllegalStateException("Không thể đọc file prompt: " + p, e);
                }
            }
        }
        throw new IllegalStateException("Không tìm thấy file system prompt cho phiên bản: " + promptVersion);
    }

    private DriftResult invalidResult(String modelName, long latencyMs, int inputChars, String error) {
        return new DriftResult(
                false,
                null,
                List.of(),
                null,
                promptVersion,
                modelName,
                latencyMs,
                inputChars,
                null,
                null,
                false,
                error
        );
    }

    private static long elapsedMs(long startNs) {
        return Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
    }

    private static String nullSafe(String s) {
        return s != null ? s : "";
    }
}
