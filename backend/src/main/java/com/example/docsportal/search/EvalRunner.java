package com.example.docsportal.search;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Trình chạy đánh giá tỷ lệ trúng (hit rate @ k=5) trên bộ câu hỏi {@code eval/questions.json}.
 * Kích hoạt bằng Spring profile {@code eval}: {@code --spring.profiles.active=eval}.
 */
@Component
@Profile("eval")
public class EvalRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);
    private static final Long EVAL_PROJECT_ID = 1L;
    private static final String EVAL_COMMIT_SHA = "a1b2c3d4e5f678901234567890abcdef12345678";
    private static final int TOP_K = 5;

    private final ObjectMapper objectMapper;
    private final DocumentSource documentSource;
    private final IndexingService indexingService;
    private final DocSearchService docSearchService;
    private final String questionsPath;
    private final String resultsDir;
    private final String embeddingProvider;
    private final String embeddingModel;

    public EvalRunner(
            ObjectMapper objectMapper,
            DocumentSource documentSource,
            IndexingService indexingService,
            DocSearchService docSearchService,
            @Value("${search.eval.questions-path:eval/questions.json}") String questionsPath,
            @Value("${search.eval.results-dir:eval/results}") String resultsDir,
            @Value("${embedding.provider:fake}") String embeddingProvider,
            @Value("${embedding.model:bge-m3}") String embeddingModel
    ) {
        this.objectMapper = objectMapper;
        this.documentSource = documentSource;
        this.indexingService = indexingService;
        this.docSearchService = docSearchService;
        this.questionsPath = questionsPath;
        this.resultsDir = resultsDir;
        this.embeddingProvider = embeddingProvider;
        this.embeddingModel = embeddingModel;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EvalQuestion(
            @JsonProperty("id") String id,
            @JsonProperty("type") String type,
            @JsonProperty("question") String question,
            @JsonProperty("expected_doc_id") String expectedDocId,
            @JsonProperty("expected_spec_key_contains") List<String> expectedSpecKeyContains
    ) {
    }

    public record TypeStats(int total, int hits, double hitRate) {
    }

    public record FailedQuestionDetail(
            String id,
            String type,
            String question,
            String expectedDocId,
            List<String> expectedSpecKeyContains,
            List<DocSearchService.DocSearchResult> top5
    ) {
    }

    public record TrapQuestionDetail(
            String id,
            String question,
            double maxScore,
            String topDocId
    ) {
    }

    public record EvalReport(
            String note,
            int documentCount,
            String embeddingInfo,
            int totalScoredQuestions,
            int totalHits,
            double overallHitRate,
            Map<String, TypeStats> byType,
            List<FailedQuestionDetail> missedQuestions,
            List<TrapQuestionDetail> trapQuestions
    ) {
    }

    @Override
    public void run(String... args) throws Exception {
        int docCount = documentSource.loadDocuments(EVAL_PROJECT_ID, EVAL_COMMIT_SHA).size();
        IndexingService.IndexStats indexStats = indexingService.indexProject(EVAL_PROJECT_ID, EVAL_COMMIT_SHA);
        log.info("Eval đã lập chỉ mục {} tài liệu ({} chunks).", indexStats.indexedDocuments(), indexStats.totalChunks());

        List<EvalQuestion> questions = loadQuestions();
        int totalScored = 0;
        int totalHits = 0;
        Map<String, int[]> typeCounters = new LinkedHashMap<>();
        List<FailedQuestionDetail> missed = new ArrayList<>();
        List<TrapQuestionDetail> traps = new ArrayList<>();

        for (EvalQuestion q : questions) {
            List<DocSearchService.DocSearchResult> top5 = docSearchService.timTrongTaiLieu(
                    EVAL_PROJECT_ID, EVAL_COMMIT_SHA, q.question(), TOP_K
            );

            if ("trap".equalsIgnoreCase(q.type()) || q.expectedDocId() == null || q.expectedDocId().isBlank()) {
                double maxScore = top5.isEmpty() ? 0.0 : top5.get(0).score();
                String topDocId = top5.isEmpty() ? "none" : top5.get(0).docId();
                traps.add(new TrapQuestionDetail(q.id(), q.question(), maxScore, topDocId));
                continue;
            }

            totalScored++;
            int[] counter = typeCounters.computeIfAbsent(q.type(), k -> new int[2]);
            counter[0]++;

            boolean hit = isHit(q, top5);
            if (hit) {
                totalHits++;
                counter[1]++;
            } else {
                missed.add(new FailedQuestionDetail(
                        q.id(),
                        q.type(),
                        q.question(),
                        q.expectedDocId(),
                        q.expectedSpecKeyContains(),
                        top5
                ));
            }
        }

        Map<String, TypeStats> byType = new LinkedHashMap<>();
        for (Map.Entry<String, int[]> entry : typeCounters.entrySet()) {
            int t = entry.getValue()[0];
            int h = entry.getValue()[1];
            double rate = t == 0 ? 0.0 : (double) h / t;
            byType.put(entry.getKey(), new TypeStats(t, h, rate));
        }

        double overallRate = totalScored == 0 ? 0.0 : (double) totalHits / totalScored;
        String note = "Số liệu tạm, dữ liệu mẫu hiện chỉ có " + docCount + " tài liệu";
        String embInfo = embeddingProvider + " (" + embeddingModel + ")";
        EvalReport report = new EvalReport(
                note,
                docCount,
                embInfo,
                totalScored,
                totalHits,
                overallRate,
                byType,
                missed,
                traps
        );

        writeReports(report);
    }

    private boolean isHit(EvalQuestion q, List<DocSearchService.DocSearchResult> top5) {
        for (DocSearchService.DocSearchResult res : top5) {
            if (!q.expectedDocId().equals(res.docId())) {
                continue;
            }
            List<String> expectedKeys = q.expectedSpecKeyContains();
            if (expectedKeys == null || expectedKeys.isEmpty()) {
                return true;
            }
            String actualKey = res.specKey() == null ? "" : res.specKey().toLowerCase(Locale.ROOT);
            for (String sub : expectedKeys) {
                if (sub != null && actualKey.contains(sub.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<EvalQuestion> loadQuestions() throws IOException {
        Path path = resolvePath(questionsPath);
        EvalQuestion[] arr = objectMapper.readValue(path.toFile(), EvalQuestion[].class);
        return List.of(arr);
    }

    private void writeReports(EvalReport report) throws IOException {
        Path dir = resolvePath(resultsDir);
        Files.createDirectories(dir);
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
        Path mdPath = dir.resolve("hit_rate_" + stamp + ".md");
        Path jsonPath = dir.resolve("hit_rate_" + stamp + ".json");

        ObjectMapper prettyMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        prettyMapper.writeValue(jsonPath.toFile(), report);

        String md = buildMarkdownReport(report);
        Files.writeString(mdPath, md);
        log.info("Đã xuất báo cáo eval:\n- Markdown: {}\n- JSON: {}", mdPath.toAbsolutePath(), jsonPath.toAbsolutePath());
        System.out.println(md);
    }

    private String buildMarkdownReport(EvalReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo đánh giá tìm kiếm tài liệu (Top-").append(TOP_K).append(")\n\n");
        sb.append("> **").append(r.note()).append("**\n\n");
        sb.append("- **Mô hình embedding:** `").append(r.embeddingInfo()).append("`\n");
        sb.append("- **Tổng số câu tính điểm:** ").append(r.totalScoredQuestions()).append("\n");
        sb.append("- **Số câu trúng:** ").append(r.totalHits()).append("\n");
        sb.append(String.format(Locale.ROOT, "- **Tỷ lệ trúng:** %.2f%%\n\n", r.overallHitRate() * 100.0));

        sb.append("## Theo từng loại câu\n\n");
        sb.append("| Loại câu | Số câu | Số trúng | Tỷ lệ trúng |\n");
        sb.append("| --- | ---: | ---: | ---: |\n");
        for (Map.Entry<String, TypeStats> e : r.byType().entrySet()) {
            TypeStats ts = e.getValue();
            sb.append(String.format(Locale.ROOT, "| %s | %d | %d | %.2f%% |\n",
                    e.getKey(), ts.total(), ts.hits(), ts.hitRate() * 100.0));
        }

        sb.append("\n## Câu bẫy (không tính tỷ lệ trúng)\n\n");
        sb.append("| ID | Câu hỏi | Điểm cao nhất | Doc trả về đầu |\n");
        sb.append("| --- | --- | ---: | --- |\n");
        for (TrapQuestionDetail t : r.trapQuestions()) {
            sb.append(String.format(Locale.ROOT, "| %s | %s | %.4f | `%s` |\n",
                    t.id(), t.question(), t.maxScore(), t.topDocId()));
        }

        sb.append("\n## Danh sách câu trượt\n\n");
        if (r.missedQuestions().isEmpty()) {
            sb.append("_Không có câu nào bị trượt._\n");
        } else {
            for (FailedQuestionDetail f : r.missedQuestions()) {
                sb.append("### ").append(f.id()).append(" (").append(f.type()).append("): ").append(f.question()).append("\n");
                sb.append("- Kỳ vọng: `").append(f.expectedDocId()).append("`, specKey chứa `")
                        .append(f.expectedSpecKeyContains()).append("`\n");
                sb.append("- Top 5 trả về:\n");
                for (int i = 0; i < f.top5().size(); i++) {
                    DocSearchService.DocSearchResult hit = f.top5().get(i);
                    sb.append(String.format(Locale.ROOT, "  %d. `%s` (spec: `%s`, score: %.4f)\n",
                            i + 1, hit.docId(), hit.specKey(), hit.score()));
                }
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    private Path resolvePath(String configured) {
        Path direct = Path.of(configured);
        if (Files.exists(direct) || (direct.getParent() != null && Files.exists(direct.getParent()))) {
            return direct;
        }
        Path parentRelative = Path.of("..").resolve(configured).normalize();
        if (Files.exists(parentRelative) || (parentRelative.getParent() != null && Files.exists(parentRelative.getParent()))) {
            return parentRelative;
        }
        return direct;
    }
}
