package com.example.docsportal.eval;

import com.example.docsportal.drift.DriftClassifier;
import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.DriftStatus;
import com.example.docsportal.drift.LlmDriftClassifier;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Trình so sánh hai phiên bản prompt ({@code drift_v2} vs {@code drift_v3}) trên tập {@code tune} và {@code holdout},
 * có kiểm soát chi phí ({@code --confirm}, {@code eval.max-llm-calls}), kiểm tra rò rỉ prompt và ghi log holdout.
 */
public class DriftCompareRunner {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final DateTimeFormatter DISPLAY_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final int DEFAULT_MAX_LLM_CALLS = 200;

    public record CaseChange(
            String caseId,
            DriftStatus trueLabel,
            DriftStatus v2Pred,
            DriftStatus v3Pred,
            String v2Reason,
            String v3Reason
    ) {
    }

    public record SplitComparison(
            String split,
            int caseCount,
            DriftEvaluator.DriftEvalReport v2Report,
            DriftEvaluator.DriftEvalReport v3Report,
            List<CaseChange> fixedCases,
            List<CaseChange> regressedCases,
            List<String> warnings
    ) {
    }

    public record CompareSummary(
            String runTimestamp,
            String model,
            int repeats,
            int estimatedCalls,
            int maxLlmCalls,
            List<String> globalWarnings,
            SplitComparison tune,
            SplitComparison holdout,
            String conclusion
    ) {
    }

    public static void validateCostGuard(
            int estimatedCalls,
            int maxLlmCalls,
            boolean confirmed) {
        if (estimatedCalls > maxLlmCalls) {
            throw new IllegalStateException(
                    "Vượt giới hạn cứng eval.max-llm-calls: ước tính " + estimatedCalls
                            + " > giới hạn " + maxLlmCalls + ". Dừng chạy để bảo vệ chi phí.");
        }
        if (!confirmed) {
            throw new IllegalStateException(
                    "Cần xác nhận chi phí trước khi gọi LLM hàng loạt (ước tính " + estimatedCalls
                            + " lượt gọi). Hãy truyền --confirm hoặc đặt eval.confirm=true.");
        }
    }

    /**
     * Ghi nhận một lần chạy trên holdout vào {@code holdout_runs.log} và trả về cảnh báo
     * nếu cùng một phiên bản prompt đã chạy trên holdout từ 2 lần trở lên.
     */
    public static String recordAndCheckHoldoutLog(
            Path logFile,
            String timestamp,
            String promptVersion,
            String model,
            int caseCount) throws IOException {
        Files.createDirectories(logFile.getParent());
        int priorCount = 0;
        if (Files.isRegularFile(logFile)) {
            for (String line : Files.readAllLines(logFile, StandardCharsets.UTF_8)) {
                if (line.contains("| prompt=" + promptVersion + " |")) {
                    priorCount++;
                }
            }
        }
        String entry = String.format(Locale.ROOT,
                "%s | prompt=%s | model=%s | cases=%d%n",
                timestamp, promptVersion, model, caseCount);
        Files.writeString(logFile, entry, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);

        if (priorCount >= 1) {
            return "CẢNH BÁO NGHIÊM TRỌNG: Phiên bản prompt '" + promptVersion
                    + "' đã được chạy trên holdout " + (priorCount + 1)
                    + " lần — holdout đang bị dùng như tập chỉnh!";
        }
        return null;
    }

    public static SplitComparison compareSplit(
            String splitName,
            String timestamp,
            DriftClassifier v2Classifier,
            DriftClassifier v3Classifier,
            List<DriftEvaluator.CaseInputPair> pairs,
            int repeats,
            double temperature) {
        DriftEvaluator evaluator = new DriftEvaluator();
        DriftEvaluator.DriftEvalReport v2 = evaluator.evaluate(
                timestamp, v2Classifier, pairs, repeats, temperature, false, true);
        DriftEvaluator.DriftEvalReport v3 = evaluator.evaluate(
                timestamp, v3Classifier, pairs, repeats, temperature, false, true);

        Map<String, DriftEvaluator.CaseOutcome> v2ById = new LinkedHashMap<>();
        for (DriftEvaluator.CaseOutcome o : v2.caseOutcomes()) {
            v2ById.put(o.caseId(), o);
        }
        Map<String, DriftEvaluator.CaseOutcome> v3ById = new LinkedHashMap<>();
        for (DriftEvaluator.CaseOutcome o : v3.caseOutcomes()) {
            v3ById.put(o.caseId(), o);
        }

        List<CaseChange> fixed = new ArrayList<>();
        List<CaseChange> regressed = new ArrayList<>();
        for (String caseId : v2ById.keySet()) {
            DriftEvaluator.CaseOutcome o2 = v2ById.get(caseId);
            DriftEvaluator.CaseOutcome o3 = v3ById.get(caseId);
            if (o3 == null) {
                continue;
            }
            if (!o2.correct() && o3.correct()) {
                fixed.add(new CaseChange(caseId, o2.trueLabel(), o2.predictedLabel(), o3.predictedLabel(),
                        o2.modelReason(), o3.modelReason()));
            } else if (o2.correct() && !o3.correct()) {
                regressed.add(new CaseChange(caseId, o2.trueLabel(), o2.predictedLabel(), o3.predictedLabel(),
                        o2.modelReason(), o3.modelReason()));
            }
        }

        List<String> warnings = new ArrayList<>();
        if (pairs.size() < 10) {
            warnings.add("Cỡ mẫu '" + splitName + "' nhỏ (" + pairs.size()
                    + " ca): chỉ 1 ca sai đã làm tỷ lệ thay đổi "
                    + (pairs.isEmpty() ? "N/A" : String.format(Locale.ROOT, "%.1f", 100.0 / pairs.size()))
                    + " điểm phần trăm.");
        }
        return new SplitComparison(splitName, pairs.size(), v2, v3,
                List.copyOf(fixed), List.copyOf(regressed), List.copyOf(warnings));
    }

    public static String renderCompareMarkdown(CompareSummary summary) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo so sánh `drift_v2` vs `drift_v3`\n\n");
        sb.append("- **Thời điểm chạy:** `").append(summary.runTimestamp()).append("`\n");
        sb.append("- **Mô hình:** `").append(summary.model()).append("`\n");
        sb.append("- **Số lần lặp (`eval.repeats`):** ").append(summary.repeats()).append("\n");
        sb.append("- **Số lượt gọi LLM ước tính / giới hạn:** ").append(summary.estimatedCalls())
                .append(" / ").append(summary.maxLlmCalls()).append("\n\n");

        if (!summary.globalWarnings().isEmpty()) {
            sb.append("## Cảnh báo\n\n");
            for (String w : summary.globalWarnings()) {
                sb.append("- ").append(w).append("\n");
            }
            sb.append("\n");
        }

        if (summary.tune() != null) {
            appendSplitSection(sb, summary.tune());
        }
        if (summary.holdout() != null) {
            appendSplitSection(sb, summary.holdout());
        }

        sb.append("## Kết luận\n\n");
        sb.append(summary.conclusion()).append("\n");
        return sb.toString();
    }

    private static void appendSplitSection(StringBuilder sb, SplitComparison sc) {
        sb.append("## Nhóm `").append(sc.split()).append("` (").append(sc.caseCount()).append(" ca)\n\n");
        for (String w : sc.warnings()) {
            sb.append("> **Lưu ý:** ").append(w).append("\n\n");
        }
        DriftEvaluator.DriftEvalReport v2 = sc.v2Report();
        DriftEvaluator.DriftEvalReport v3 = sc.v3Report();
        sb.append("| Chỉ số | `drift_v2` | `drift_v3` |\n");
        sb.append("| --- | --- | --- |\n");
        sb.append("| Độ chính xác tổng | ").append(v2.overallAccuracy().formatted()).append(" | ").append(v3.overallAccuracy().formatted()).append(" |\n");
        sb.append("| Tỷ lệ báo nhầm (False Alarm) | ").append(v2.falseAlarmRate().formatted()).append(" | ").append(v3.falseAlarmRate().formatted()).append(" |\n");
        sb.append("| Tỷ lệ bỏ sót (Miss Rate) | ").append(v2.missRate().formatted()).append(" | ").append(v3.missRate().formatted()).append(" |\n");
        sb.append("| Precision `affected_doc_ids` | ").append(v2.docSelectionPrecision().formatted()).append(" | ").append(v3.docSelectionPrecision().formatted()).append(" |\n");
        sb.append("| Recall `affected_doc_ids` | ").append(v2.docSelectionRecall().formatted()).append(" | ").append(v3.docSelectionRecall().formatted()).append(" |\n");
        sb.append("| Đầu ra không hợp lệ | ").append(v2.invalidRate().formatted()).append(" | ").append(v3.invalidRate().formatted()).append(" |\n");
        sb.append("| Ca không nhất quán khi lặp | ").append(v2.inconsistentCasesCount()).append("/").append(v2.evaluatedCasesCount())
                .append(" | ").append(v3.inconsistentCasesCount()).append("/").append(v3.evaluatedCasesCount()).append(" |\n");
        sb.append("| Tiền lọc (không gọi LLM) | ").append(v2.prefilteredRunsCount()).append("/").append(v2.totalRunsCount())
                .append(" | ").append(v3.prefilteredRunsCount()).append("/").append(v3.totalRunsCount()).append(" |\n");
        sb.append(String.format(Locale.ROOT, "| Độ trễ TB (ms) | %.1f | %.1f |%n", v2.avgLatencyMs(), v3.avgLatencyMs()));
        sb.append("| Token đầu vào TB | ").append(fmtOpt(v2.avgInputTokens())).append(" | ").append(fmtOpt(v3.avgInputTokens())).append(" |\n");
        sb.append("| Token đầu ra TB | ").append(fmtOpt(v2.avgOutputTokens())).append(" | ").append(fmtOpt(v3.avgOutputTokens())).append(" |\n\n");

        sb.append("**Ca được sửa (v2 sai -> v3 đúng):** ");
        if (sc.fixedCases().isEmpty()) {
            sb.append("_(không có)_\n");
        } else {
            sb.append("\n");
            for (CaseChange c : sc.fixedCases()) {
                sb.append("- `").append(c.caseId()).append("` (thật=`").append(c.trueLabel())
                        .append("`, v2=`").append(c.v2Pred()).append("` -> v3=`").append(c.v3Pred())
                        .append("`): ").append(c.v3Reason()).append("\n");
            }
        }
        sb.append("**Ca bị hỏng (v2 đúng -> v3 sai):** ");
        if (sc.regressedCases().isEmpty()) {
            sb.append("_(không có)_\n\n");
        } else {
            sb.append("\n");
            for (CaseChange c : sc.regressedCases()) {
                sb.append("- `").append(c.caseId()).append("` (thật=`").append(c.trueLabel())
                        .append("`, v2=`").append(c.v2Pred()).append("` -> v3=`").append(c.v3Pred())
                        .append("`): ").append(c.v3Reason()).append("\n");
            }
            sb.append("\n");
        }
    }

    private static String fmtOpt(Double val) {
        return val == null ? "N/A" : String.format(Locale.ROOT, "%.1f", val);
    }

    public static String renderErrorAnalysisMarkdown(DriftEvaluator.DriftEvalReport v2TuneReport, String timestamp) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Phân tích lỗi `drift_v2` trên nhóm `tune`\n\n");
        sb.append("- **Thời điểm:** `").append(timestamp).append("`\n");
        sb.append("- **Độ chính xác:** ").append(v2TuneReport.overallAccuracy().formatted()).append("\n");
        sb.append("- **Độ phủ ứng viên (`relatedDocs`):** ").append(v2TuneReport.candidateCoverageRecall().formatted()).append("\n");
        sb.append("> **Lưu ý ranh giới:** Lỗi do `relatedDocs` không chứa tài liệu cần viết lại là lỗi ánh xạ ứng viên (báo cho Phúc), KHÔNG phải lỗi prompt.\n\n");

        List<DriftEvaluator.CaseOutcome> errors = v2TuneReport.caseOutcomes().stream()
                .filter(o -> !o.correct() || o.isFalseAlarm() || o.isMissedMajor())
                .toList();

        if (errors.isEmpty()) {
            sb.append("_Không có ca báo nhầm hay bỏ sót nào trên nhóm `tune` trong lần chạy này._\n");
            return sb.toString();
        }

        sb.append("| Mã ca | Loại lỗi | Thật / Đoán | Nhóm gợi ý tự động | Nguyên nhân thật (người điền) | Diff ngắn | Lý do mô hình | Tài liệu đưa vào |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- | --- |\n");
        for (DriftEvaluator.CaseOutcome o : errors) {
            String kind = o.isFalseAlarm() ? "BÁO NHẦM" : (o.isMissedMajor() ? "BỎ SÓT" : "SAI KHÁC");
            String tag = suggestErrorTag(o);
            sb.append("| `").append(o.caseId()).append("` | ").append(kind)
                    .append(" | `").append(o.trueLabel()).append("` / `").append(o.predictedLabel()).append("`")
                    .append(" | `").append(tag).append("` | ")
                    .append(" | ").append(esc(o.diffSnippet()))
                    .append(" | ").append(esc(o.modelReason()))
                    .append(" | ").append(String.join(", ", o.candidateDocIds()))
                    .append(" |\n");
        }
        return sb.toString();
    }

    static String suggestErrorTag(DriftEvaluator.CaseOutcome o) {
        if (!o.valid()) {
            return "INVALID_OUTPUT";
        }
        if (o.trueLabel() == DriftStatus.MAJOR_DRIFT) {
            boolean anyExpMissingFromCandidates = o.expectedAffectedDocIds().stream()
                    .anyMatch(id -> !o.candidateDocIds().contains(id));
            if (anyExpMissingFromCandidates) {
                return "CANDIDATE_MAPPING_ERROR (báo Phúc)";
            }
            if (o.predictedLabel() == DriftStatus.MAJOR_DRIFT && !o.predictedAffectedDocIds().equals(o.expectedAffectedDocIds())) {
                if (o.predictedAffectedDocIds().contains("doc_overview")) {
                    return "OVERVIEW_DOC_CONFUSION";
                }
                return "WRONG_DOC_SELECTED";
            }
            String desc = o.description() != null ? o.description().toLowerCase(Locale.ROOT) : "";
            if (desc.contains("route") || desc.contains("endpoint") || desc.contains("function")) {
                return "MISSED_NEW_ROUTE_OR_FUNCTION";
            }
            return "MISSED_BEHAVIOR_CHANGE";
        }
        String desc = o.description() != null ? o.description().toLowerCase(Locale.ROOT) : "";
        if (desc.contains("format") || desc.contains("spacing")) {
            return "FORMAT_ONLY_SPACING";
        }
        if (desc.contains("comment") || desc.contains("log") || desc.contains("document")) {
            return "COMMENT_OR_LOG";
        }
        if (desc.contains("rename")) {
            return "RENAME_LOCAL";
        }
        return "FALSE_ALARM_OTHER";
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }

    public static void main(String[] args) throws Exception {
        boolean confirm = "true".equalsIgnoreCase(System.getProperty("eval.confirm", "false"));
        for (String arg : args) {
            if ("--confirm".equals(arg)) {
                confirm = true;
            }
        }
        int maxLlmCalls = Integer.parseInt(System.getProperty("eval.max-llm-calls", String.valueOf(DEFAULT_MAX_LLM_CALLS)));
        int repeats = Integer.parseInt(System.getProperty("eval.repeats", "1"));
        double temperature = Double.parseDouble(System.getProperty("drift.temperature", "0.0"));

        ObjectMapper mapper = new ObjectMapper();
        Path tunePath = resolvePath("eval/drift_cases_dev.json");
        Path holdoutPath = resolvePath("eval/drift_cases_test.json");
        Path allCasesPath = resolvePath("eval/drift_cases.json");
        Path snapshotPath = resolvePath(System.getProperty("eval.snapshot", "eval/raw_results/raw_result_58629bb.json"));
        Path resultsDir = resolvePath("eval/results");
        Files.createDirectories(resultsDir);

        List<DriftCase> tuneCases = mapper.readValue(tunePath.toFile(), new TypeReference<List<DriftCase>>() {});
        List<DriftCase> holdoutCases = mapper.readValue(holdoutPath.toFile(), new TypeReference<List<DriftCase>>() {});
        List<DriftCase> allCases = mapper.readValue(allCasesPath.toFile(), new TypeReference<List<DriftCase>>() {});

        // Kiểm tra rò rỉ dữ liệu vào prompts/drift_v3.md TRƯỚC KHI gọi LLM
        Map<String, String> patchesById = new LinkedHashMap<>();
        for (DriftCase dc : allCases) {
            Path p = resolvePath("eval/patches/" + dc.caseId() + ".patch");
            if (Files.isRegularFile(p)) {
                patchesById.put(dc.caseId(), Files.readString(p, StandardCharsets.UTF_8));
            }
        }
        String v3PromptText = Files.readString(resolvePath("prompts/drift_v3.md"), StandardCharsets.UTF_8);
        PromptLeakageChecker.LeakageReport leakage = new PromptLeakageChecker().check(v3PromptText, allCases, patchesById);
        if (leakage.leaked()) {
            throw new IllegalStateException("PHÁT HIỆN RÒ RỈ PROMPT trong drift_v3.md: " + leakage.findings());
        }

        int estimatedCalls = (tuneCases.size() + holdoutCases.size()) * repeats * 2;
        System.out.println("=== ƯỚC TÍNH CHI PHÍ ===");
        System.out.println("Tune: " + tuneCases.size() + " ca, Holdout: " + holdoutCases.size()
                + " ca, Repeats: " + repeats + ", Versions: 2 -> Tổng ước tính: " + estimatedCalls + " lượt gọi LLM.");
        validateCostGuard(estimatedCalls, maxLlmCalls, confirm);

        Map<String, String> env = loadDotEnv();
        String apiKey = firstNonBlank(System.getenv("LLM_API_KEY"), env.get("LLM_API_KEY"), "");
        String model = firstNonBlank(System.getenv("LLM_MODEL"), env.get("LLM_MODEL"),
                com.example.docsportal.ai.GeminiLLMClient.DEFAULT_GEMINI_MODEL);

        com.example.docsportal.ai.LLMClient llmClient = new com.example.docsportal.ai.GeminiLLMClient(mapper, apiKey, model);
        LlmDriftClassifier v2Classifier = new LlmDriftClassifier(llmClient, mapper, "drift_v2", temperature, 6000, 20000, 4000, true);
        LlmDriftClassifier v3Classifier = new LlmDriftClassifier(llmClient, mapper, "drift_v3", temperature, 6000, 20000, 4000, true);

        JobResult snapshot = mapper.readValue(snapshotPath.toFile(), JobResult.class);
        List<CodeMapNode> allNodes = snapshot.codeMap() != null ? snapshot.codeMap() : List.of();
        List<DocumentDto> allDocs = snapshot.documents() != null ? snapshot.documents() : List.of();
        EvalDriftInputBuilder inputBuilder = new EvalDriftInputBuilder();

        List<DriftEvaluator.CaseInputPair> tunePairs = buildPairs(tuneCases, patchesById, inputBuilder, allNodes, allDocs);
        List<DriftEvaluator.CaseInputPair> holdoutPairs = buildPairs(holdoutCases, patchesById, inputBuilder, allNodes, allDocs);

        LocalDateTime now = LocalDateTime.now();
        String stamp = FILE_TS.format(now);
        String displayNow = DISPLAY_TS.format(now);

        SplitComparison tuneCmp = compareSplit("tune", displayNow, v2Classifier, v3Classifier, tunePairs, repeats, temperature);
        SplitComparison holdoutCmp = compareSplit("holdout", displayNow, v2Classifier, v3Classifier, holdoutPairs, repeats, temperature);

        // Ghi log holdout và cảnh báo nếu chạy lặp
        List<String> globalWarnings = new ArrayList<>();
        Path holdoutLog = resultsDir.resolve("holdout_runs.log");
        String w2 = recordAndCheckHoldoutLog(holdoutLog, displayNow, "drift_v2", model, holdoutPairs.size());
        String w3 = recordAndCheckHoldoutLog(holdoutLog, displayNow, "drift_v3", model, holdoutPairs.size());
        if (w2 != null) {
            globalWarnings.add(w2);
        }
        if (w3 != null) {
            globalWarnings.add(w3);
        }

        String conclusion = buildConclusion(tuneCmp, holdoutCmp);
        CompareSummary summary = new CompareSummary(
                displayNow, model, repeats, estimatedCalls, maxLlmCalls,
                List.copyOf(globalWarnings), tuneCmp, holdoutCmp, conclusion);

        ObjectMapper pretty = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        Path v2TuneJson = resultsDir.resolve("drift_eval_v2_tune_" + stamp + ".json");
        Path errMd = resultsDir.resolve("drift_error_analysis_" + stamp + ".md");
        Path cmpJson = resultsDir.resolve("drift_compare_v2_v3_" + stamp + ".json");
        Path cmpMd = resultsDir.resolve("drift_compare_v2_v3_" + stamp + ".md");

        pretty.writeValue(v2TuneJson.toFile(), tuneCmp.v2Report());
        Files.writeString(errMd, renderErrorAnalysisMarkdown(tuneCmp.v2Report(), displayNow), StandardCharsets.UTF_8);
        pretty.writeValue(cmpJson.toFile(), summary);
        Files.writeString(cmpMd, renderCompareMarkdown(summary), StandardCharsets.UTF_8);

        System.out.println("=== DRIFT COMPARE COMPLETED ===");
        System.out.println("v2 tune JSON: " + v2TuneJson.toAbsolutePath());
        System.out.println("Error analysis MD: " + errMd.toAbsolutePath());
        System.out.println("Compare MD: " + cmpMd.toAbsolutePath());
        System.out.println("Compare JSON: " + cmpJson.toAbsolutePath());
        System.out.println("Holdout log: " + holdoutLog.toAbsolutePath());
    }

    private static String buildConclusion(SplitComparison tune, SplitComparison holdout) {
        double v2Tune = tune.v2Report().overallAccuracy().rate();
        double v3Tune = tune.v3Report().overallAccuracy().rate();
        double v2Hold = holdout.v2Report().overallAccuracy().rate();
        double v3Hold = holdout.v3Report().overallAccuracy().rate();

        if (v3Hold > v2Hold) {
            return "Trên nhóm `holdout`, `drift_v3` đạt độ chính xác cao hơn `drift_v2` ("
                    + holdout.v3Report().overallAccuracy().formatted() + " so với "
                    + holdout.v2Report().overallAccuracy().formatted() + "). "
                    + "Tuy nhiên cỡ mẫu nhỏ, cần mở rộng thêm ca trước khi kết luận chắc chắn.";
        }
        if (v3Tune > v2Tune && v3Hold <= v2Hold) {
            return "Cảnh báo nghi ngờ quá khớp: `drift_v3` tốt hơn trên `tune` nhưng không hơn trên `holdout` ("
                    + holdout.v3Report().overallAccuracy().formatted() + " so với "
                    + holdout.v2Report().overallAccuracy().formatted() + ").";
        }
        return "Chưa thấy cải thiện rõ rệt của `drift_v3` so với `drift_v2` trên `holdout` ("
                + holdout.v3Report().overallAccuracy().formatted() + " so với "
                + holdout.v2Report().overallAccuracy().formatted() + "). Cỡ mẫu nhỏ, giữ nguyên cấu hình mặc định `drift_v2` cho đến khi có thêm ca.";
    }

    private static List<DriftEvaluator.CaseInputPair> buildPairs(
            List<DriftCase> cases,
            Map<String, String> patchesById,
            EvalDriftInputBuilder builder,
            List<CodeMapNode> allNodes,
            List<DocumentDto> allDocs) {
        List<DriftEvaluator.CaseInputPair> pairs = new ArrayList<>();
        for (DriftCase dc : cases) {
            String patch = patchesById.getOrDefault(dc.caseId(), "");
            DriftInput input = builder.build("1", dc, patch, allNodes, allDocs);
            pairs.add(new DriftEvaluator.CaseInputPair(dc, input));
        }
        return pairs;
    }

    private static Map<String, String> loadDotEnv() {
        Map<String, String> map = new LinkedHashMap<>();
        for (Path candidate : List.of(Path.of(".env"), Path.of("..", ".env"))) {
            if (Files.isRegularFile(candidate)) {
                try {
                    for (String line : Files.readAllLines(candidate, StandardCharsets.UTF_8)) {
                        String t = line.trim();
                        if (t.isEmpty() || t.startsWith("#")) {
                            continue;
                        }
                        int eq = t.indexOf('=');
                        if (eq > 0) {
                            map.put(t.substring(0, eq).trim(), t.substring(eq + 1).trim());
                        }
                    }
                } catch (IOException ignored) {
                }
                break;
            }
        }
        return map;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return "";
    }

    private static Path resolvePath(String rawPath) {
        Path direct = Path.of(rawPath);
        if (Files.exists(direct) || (direct.getParent() != null && Files.exists(direct.getParent()))) {
            return direct;
        }
        Path parent = Path.of("..").resolve(rawPath).normalize();
        if (Files.exists(parent) || (parent.getParent() != null && Files.exists(parent.getParent()))) {
            return parent;
        }
        return direct;
    }
}
