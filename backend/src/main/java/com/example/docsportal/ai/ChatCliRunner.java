package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.search.EvalRunner;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.stream.Collectors;

@Component
@Profile("chat-cli")
public class ChatCliRunner implements CommandLineRunner {

    private static final Long PROJECT_ID = 1L;
    private static final String REPO_URL = "https://github.com/LeMinhSang2k5/TodoAppCloud";
    private static final String DEFAULT_COMMIT_SHA = "a1b2c3d4e5f678901234567890abcdef12345678";
    private static final long SLEEP_BETWEEN_QUESTIONS_MS = 6000;

    private final IndexingService indexingService;
    private final ChatAgentService chatAgentService;
    private final CitationVerifier citationVerifier;
    private final SourceFileRepository sourceFileRepository;
    private final ObjectMapper mapper;

    public ChatCliRunner(
            IndexingService indexingService,
            ChatAgentService chatAgentService,
            CitationVerifier citationVerifier,
            SourceFileRepository sourceFileRepository,
            ObjectMapper mapper
    ) {
        this.indexingService = indexingService;
        this.chatAgentService = chatAgentService;
        this.citationVerifier = citationVerifier;
        this.sourceFileRepository = sourceFileRepository;
        this.mapper = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
    }

    private String resolveCommitSha() {
        if (sourceFileRepository != null) {
            return sourceFileRepository.findLatestCommitShaByProjectId(PROJECT_ID)
                    .filter(s -> s != null && !s.isBlank())
                    .map(String::trim)
                    .orElse(DEFAULT_COMMIT_SHA);
        }
        return DEFAULT_COMMIT_SHA;
    }

    /** Kết quả một câu hỏi ở một phiên bản prompt. */
    record Row(
            String id, String type, String question, String promptVersion, String model, int toolCalls, int tokensUsed,
            boolean found, int citationsReturned, int citationsValid, int citationsRemoved,
            boolean correct, String warning, String answer
    ) {}

    /** Số liệu tổng hợp của một phiên bản prompt (bao gồm độ chính xác và chi phí). */
    record Summary(
            String version, int singleCorrect, int singleTotal, int multiCorrect, int multiTotal,
            int citValid, int citTotal, int trapCorrect, int trapTotal,
            int totalToolCalls, int totalTokens, int totalQuestions
    ) {
        double singleRate() { return pct(singleCorrect, singleTotal); }
        double multiRate() { return pct(multiCorrect, multiTotal); }
        double citationAccuracy() { return pct(citValid, citTotal); }
        double trapRate() { return pct(trapCorrect, trapTotal); }
        double avgToolCalls() { return totalQuestions == 0 ? 0.0 : (double) totalToolCalls / totalQuestions; }
        double avgTokens() { return totalQuestions == 0 ? 0.0 : (double) totalTokens / totalQuestions; }
    }

    @Override
    public void run(String... args) throws Exception {
        String commitSha = resolveCommitSha();
        indexingService.indexProject(PROJECT_ID, commitSha);

        for (String arg : args) {
            if ("--eval-v3".equalsIgnoreCase(arg)) {
                runEvalV3Questions(commitSha);
                System.exit(0);
                return;
            }
            if ("--eval".equalsIgnoreCase(arg) || "eval".equalsIgnoreCase(arg)) {
                runEval25Questions(commitSha);
                System.exit(0);
                return;
            }
        }

        System.out.println("=== Chat CLI (v1/v2/v3, commit=" + commitSha + ") === go '--eval' de so sanh v1/v2, "
                + "'--eval-v3' de so sanh v1/v2/v3, 'v1: <cau hoi>' / 'v2: <cau hoi>' / 'v3: <cau hoi>' de hoi "
                + "(mac dinh v3), 'exit' de thoat");

        try (Scanner sc = new Scanner(System.in, StandardCharsets.UTF_8)) {
            while (true) {
                System.out.print("\nCau hoi > ");
                if (!sc.hasNextLine()) break;
                String input = sc.nextLine().trim();
                if (input.isEmpty()) continue;
                if ("exit".equalsIgnoreCase(input)) break;

                try {
                    if ("eval".equalsIgnoreCase(input)) {
                        runEval25Questions(commitSha);
                        continue;
                    }
                    if ("eval-v3".equalsIgnoreCase(input)) {
                        runEvalV3Questions(commitSha);
                        continue;
                    }
                    String version = "v3";
                    String question = input;
                    if (input.regionMatches(true, 0, "v1:", 0, 3)
                            || input.regionMatches(true, 0, "v2:", 0, 3)
                            || input.regionMatches(true, 0, "v3:", 0, 3)) {
                        version = input.substring(0, 2).toLowerCase();
                        question = input.substring(3).trim();
                    }
                    ChatAgentService.ChatResponse res =
                            chatAgentService.ask(PROJECT_ID, REPO_URL, commitSha, question, version);
                    System.out.println(mapper.writeValueAsString(res));
                } catch (Exception e) {
                    System.err.println("\n[LOI] " + e.getMessage());
                }
            }
        }
        System.exit(0);
    }

    private void runEval25Questions(String commitSha) throws Exception {
        Path qPath = resolveQuestionsPath();
        Path outPath = qPath.getParent().resolve("results_v2.md");
        EvalRunner.EvalQuestion[] qs = mapper.readValue(qPath.toFile(), EvalRunner.EvalQuestion[].class);

        List<Row> v1Rows = evalVersion("v1", commitSha, qs);
        List<Row> v2Rows = evalVersion("v2", commitSha, qs);

        String report = buildReport(commitSha, qs.length, v1Rows, v2Rows);
        Files.writeString(outPath, report, StandardCharsets.UTF_8);
        System.out.println("\n>>> DA LUU KET QUA SO SANH v1 vs v2 VAO FILE: " + outPath.toAbsolutePath());
    }

    private void runEvalV3Questions(String commitSha) throws Exception {
        Path qPath = resolveQuestionsPath();
        Path outPath = qPath.getParent().resolve("results_v3.md");
        EvalRunner.EvalQuestion[] qs = mapper.readValue(qPath.toFile(), EvalRunner.EvalQuestion[].class);

        List<Row> v1Rows = evalVersion("v1", commitSha, qs);
        List<Row> v2Rows = evalVersion("v2", commitSha, qs);
        List<Row> v3Rows = evalVersion("v3", commitSha, qs);

        String report = buildV3Report(commitSha, qs.length, v1Rows, v2Rows, v3Rows);
        Files.writeString(outPath, report, StandardCharsets.UTF_8);
        System.out.println("\n>>> DA LUU KET QUA SO SANH v1 vs v2 vs v3 VAO FILE: " + outPath.toAbsolutePath());
    }

    private Path resolveQuestionsPath() {
        Path localPath = Path.of("eval/questions.json");
        return Files.exists(localPath) ? localPath : Path.of("../eval/questions.json");
    }

    private List<Row> evalVersion(String version, String commitSha, EvalRunner.EvalQuestion[] qs) throws Exception {
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < qs.length; i++) {
            EvalRunner.EvalQuestion q = qs[i];
            ChatAgentService.ChatResponse res;
            try {
                res = chatAgentService.ask(PROJECT_ID, REPO_URL, commitSha, q.question(), version);
            } catch (Exception e) {
                res = new ChatAgentService.ChatResponse("LỖI: " + e.getMessage(), List.of(), false,
                        null, version, chatAgentService.getModelName(), 0, 0);
            }
            Row row = toRow(q, version, commitSha, res);
            rows.add(row);
            System.out.println("\n[" + version + " " + q.id() + " - " + q.type() + "] " + q.question());
            System.out.println(mapper.writeValueAsString(res));
            if (i < qs.length - 1) {
                Thread.sleep(SLEEP_BETWEEN_QUESTIONS_MS);
            }
        }
        return rows;
    }

    Row toRow(EvalRunner.EvalQuestion q, String version, String commitSha, ChatAgentService.ChatResponse res) {
        boolean isTrap = isTrap(q);
        List<ChatAgentService.Citation> cits = res.citations() == null ? List.of() : res.citations();
        CitationVerifier.Report report = citationVerifier.verifyAll(PROJECT_ID, commitSha, cits);
        int valid = report.validCitations().size();
        long distinctValidFiles = report.validCitations().stream()
                .map(ChatAgentService.Citation::filePath).distinct().count();
        boolean allValid = !cits.isEmpty() && report.invalid().isEmpty();

        boolean correct;
        if (isTrap) {
            correct = !res.found() && cits.isEmpty();
        } else if ("multi_file".equalsIgnoreCase(q.type())) {
            correct = res.found() && allValid && distinctValidFiles >= 2;
        } else {
            correct = res.found() && allValid;
        }
        String model = res.model() != null ? res.model() : chatAgentService.getModelName();
        return new Row(q.id(), q.type(), q.question(), version, model, res.toolCallsCount(), res.tokensUsed(),
                res.found(), cits.size(), valid, res.unverifiedCitationsRemoved(),
                correct, res.warning(), res.answer());
    }

    private static boolean isTrap(EvalRunner.EvalQuestion q) {
        return "trap".equalsIgnoreCase(q.type());
    }

    static Summary summarize(String version, List<Row> rows) {
        int sc = 0, st = 0, mc = 0, mt = 0, cv = 0, ct = 0, tc = 0, tt = 0;
        int totalToolCalls = 0, totalTokens = 0;
        for (Row r : rows) {
            totalToolCalls += Math.max(0, r.toolCalls());
            totalTokens += Math.max(0, r.tokensUsed());
            if ("trap".equalsIgnoreCase(r.type())) {
                tt++;
                if (r.correct()) tc++;
                continue;
            }
            // Citation Accuracy: citation hợp lệ / (citation trả về + citation đã bị loại ở vòng tự kiểm tra)
            cv += r.citationsValid();
            ct += r.citationsReturned() + r.citationsRemoved();
            if ("multi_file".equalsIgnoreCase(r.type())) {
                mt++;
                if (r.correct()) mc++;
            } else {
                st++;
                if (r.correct()) sc++;
            }
        }
        return new Summary(version, sc, st, mc, mt, cv, ct, tc, tt, totalToolCalls, totalTokens, rows.size());
    }

    private String buildReport(String commitSha, int total, List<Row> v1Rows, List<Row> v2Rows) {
        Summary s1 = summarize("v1", v1Rows);
        Summary s2 = summarize("v2", v2Rows);
        StringBuilder sb = new StringBuilder();
        sb.append("# Chat V2 Evaluation Results — so sánh v1 vs v2 (").append(total).append(" câu - Tuần 4)\n\n");
        sb.append("- **Model:** `").append(chatAgentService.getModelName()).append("`\n");
        sb.append("- **Commit:** `").append(commitSha).append("`\n");
        sb.append("- **Tiêu chí đúng:** câu 1 file = `found` và mọi citation xác minh được; câu nhiều file = như trên và ≥ 2 file khác nhau; ")
                .append("câu bẫy = `found:false` và `citations:[]`.\n");
        sb.append("- **Citation Accuracy:** citation xác minh được (file tồn tại ở đúng commit, `1 <= start <= end <= total_lines`) ")
                .append("/ (citation trả về + citation bị loại ở vòng tự kiểm tra), trên các câu không phải câu bẫy.\n\n");

        sb.append("## Bảng so sánh tổng hợp\n\n");
        sb.append("| Chỉ số | v1 | v2 |\n|---|---|---|\n");
        sb.append(metricRow("Tỷ lệ đúng câu 1 file", s1.singleCorrect(), s1.singleTotal(), s2.singleCorrect(), s2.singleTotal()));
        sb.append(metricRow("Tỷ lệ đúng câu nhiều file (2–3 file)", s1.multiCorrect(), s1.multiTotal(), s2.multiCorrect(), s2.multiTotal()));
        sb.append(metricRow("Citation Accuracy", s1.citValid(), s1.citTotal(), s2.citValid(), s2.citTotal()));
        sb.append(metricRow("Tỷ lệ từ chối đúng câu bẫy (found:false)", s1.trapCorrect(), s1.trapTotal(), s2.trapCorrect(), s2.trapTotal()));
        sb.append("\n");

        sb.append("## Bảng chi tiết từng câu\n\n");
        sb.append("| ID | Loại | prompt_version | model | tool_calls_count | tokens_used | found | Citation hợp lệ/trả về | Đúng | Warning |\n");
        sb.append("|---|---|---|---|---:|---:|---|---|---|---|\n");
        for (List<Row> rows : List.of(v1Rows, v2Rows)) {
            for (Row r : rows) {
                sb.append(String.format(Locale.ROOT, "| %s | %s | %s | `%s` | %d | %d | %s | %d/%d | %s | %s |%n",
                        r.id(), r.type(), r.promptVersion(), r.model(), r.toolCalls(), r.tokensUsed(), r.found(),
                        r.citationsValid(), r.citationsReturned(), r.correct() ? "✅" : "❌",
                        r.warning() == null ? "" : r.warning()));
            }
        }
        sb.append("\n## Câu trả lời chi tiết\n\n");
        for (List<Row> rows : List.of(v1Rows, v2Rows)) {
            for (Row r : rows) {
                sb.append("<details><summary>[").append(r.promptVersion()).append(' ').append(r.id()).append(" - ")
                        .append(r.type()).append("] ").append(r.question().replace("|", "\\|")).append("</summary>\n\n")
                        .append(r.answer() == null ? "" : r.answer().lines().collect(Collectors.joining("\n"))).append("\n\n</details>\n\n");
            }
        }
        return sb.toString();
    }

    String buildV3Report(String commitSha, int total, List<Row> v1Rows,
                         List<Row> v2Rows, List<Row> v3Rows) {
        List<List<Row>> versions = List.of(v1Rows, v2Rows, v3Rows);
        Summary s1 = summarize("v1", v1Rows);
        Summary s2 = summarize("v2", v2Rows);
        Summary s3 = summarize("v3", v3Rows);
        StringBuilder sb = new StringBuilder();
        sb.append("# Chat V3 Evaluation Results — so sánh v1 vs v2 vs v3 (")
                .append(total).append(" câu - Tuần 5)\n\n");
        sb.append("- **Model:** `").append(chatAgentService.getModelName()).append("`\n");
        sb.append("- **Commit:** `").append(commitSha).append("`\n");
        sb.append("- **Tiêu chí đúng:** câu 1 file = `found` và mọi citation xác minh được; câu nhiều file = như trên và ≥ 2 file khác nhau; ")
                .append("câu bẫy = `found:false` và `citations:[]`.\n");
        sb.append("- **Citation Accuracy:** citation xác minh được / (citation trả về + citation bị loại khi tự kiểm tra), trên các câu không phải câu bẫy.\n\n");
        sb.append("- **Kiểm soát chi phí:** giới hạn tối đa `").append(ChatAgentService.MAX_TOOL_CALLS)
                .append("` lượt công cụ/câu, tối đa `").append(ChatAgentService.MAX_VERIFY_ROUNDS)
                .append("` vòng tự kiểm tra trích dẫn, tối đa `").append(GeminiLLMClient.MAX_RETRIES)
                .append("` lần retry HTTP 429/503.\n\n");
        sb.append("## Bảng so sánh tổng hợp\n\n");
        sb.append("| Chỉ số | v1 | v2 | v3 |\n|---|---|---|---|\n");
        sb.append(metricRow("Tỷ lệ đúng câu 1 file", s1.singleCorrect(), s1.singleTotal(),
                s2.singleCorrect(), s2.singleTotal(), s3.singleCorrect(), s3.singleTotal()));
        sb.append(metricRow("Tỷ lệ đúng câu nhiều file (2–3 file)", s1.multiCorrect(), s1.multiTotal(),
                s2.multiCorrect(), s2.multiTotal(), s3.multiCorrect(), s3.multiTotal()));
        sb.append(metricRow("Citation Accuracy", s1.citValid(), s1.citTotal(),
                s2.citValid(), s2.citTotal(), s3.citValid(), s3.citTotal()));
        sb.append(metricRow("Tỷ lệ từ chối đúng câu bẫy (found:false)", s1.trapCorrect(), s1.trapTotal(),
                s2.trapCorrect(), s2.trapTotal(), s3.trapCorrect(), s3.trapTotal()));
        sb.append(String.format(Locale.ROOT,
                "| Tổng lượt gọi công cụ (TB/câu) | %d (%.2f) | %d (%.2f) | %d (%.2f) |%n",
                s1.totalToolCalls(), s1.avgToolCalls(),
                s2.totalToolCalls(), s2.avgToolCalls(),
                s3.totalToolCalls(), s3.avgToolCalls()));
        sb.append(String.format(Locale.ROOT,
                "| Tổng token sử dụng (TB/câu) | %d (%.0f) | %d (%.0f) | %d (%.0f) |%n",
                s1.totalTokens(), s1.avgTokens(),
                s2.totalTokens(), s2.avgTokens(),
                s3.totalTokens(), s3.avgTokens()));
        sb.append("\n## Bảng chi tiết từng câu\n\n");
        sb.append("| ID | Loại | prompt_version | model | tool_calls_count | tokens_used | found | Citation hợp lệ/trả về | Đúng | Warning |\n");
        sb.append("|---|---|---|---|---:|---:|---|---|---|---|\n");
        for (List<Row> rows : versions) {
            for (Row r : rows) {
                sb.append(String.format(Locale.ROOT, "| %s | %s | %s | `%s` | %d | %d | %s | %d/%d | %s | %s |%n",
                        r.id(), r.type(), r.promptVersion(), r.model(), r.toolCalls(), r.tokensUsed(), r.found(),
                        r.citationsValid(), r.citationsReturned(), r.correct() ? "✅" : "❌",
                        r.warning() == null ? "" : r.warning()));
            }
        }
        sb.append("\n## Câu trả lời chi tiết\n\n");
        for (List<Row> rows : versions) {
            for (Row r : rows) {
                sb.append("<details><summary>[").append(r.promptVersion()).append(' ').append(r.id()).append(" - ")
                        .append(r.type()).append("] ").append(r.question().replace("|", "\\|"))
                        .append("</summary>\n\n")
                        .append(r.answer() == null ? "" : r.answer().lines().collect(Collectors.joining("\n")))
                        .append("\n\n</details>\n\n");
            }
        }
        return sb.toString();
    }

    private static String metricRow(String name, int c1, int t1, int c2, int t2) {
        return String.format(Locale.ROOT, "| %s | %d/%d (%.2f%%) | %d/%d (%.2f%%) |%n",
                name, c1, t1, pct(c1, t1), c2, t2, pct(c2, t2));
    }

    private static String metricRow(String name, int c1, int t1, int c2, int t2, int c3, int t3) {
        return String.format(Locale.ROOT, "| %s | %d/%d (%.2f%%) | %d/%d (%.2f%%) | %d/%d (%.2f%%) |%n",
                name, c1, t1, pct(c1, t1), c2, t2, pct(c2, t2), c3, t3, pct(c3, t3));
    }

    private static double pct(int a, int b) {
        return b == 0 ? 0.0 : a * 100.0 / b;
    }
}
