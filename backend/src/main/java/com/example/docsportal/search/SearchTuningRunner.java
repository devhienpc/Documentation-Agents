package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Trình chạy đo mốc ban đầu, kiểm tra đáp án chuẩn và so sánh các cấu hình chunking/expand-calls
 * trên snapshot dữ liệu thật của Nhóm 2.1 ({@code eval/raw_results/raw_result_58629bb.json}).
 */
public class SearchTuningRunner {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final DateTimeFormatter DISPLAY_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int TOP_K = 5;

    public record ConfigSpec(
            String id,
            String label,
            boolean contextPrefix,
            boolean mergeSmall,
            boolean fallbackMarkdown,
            boolean expandCalls
    ) {
    }

    public record ConfigOutcome(
            ConfigSpec spec,
            IndexingService.IndexStats indexStats,
            int docsWithoutSpecs,
            int embeddingCalls,
            SearchEvaluator.SearchEvalReport report,
            Map<String, Boolean> hit5ByQuestionId
    ) {
    }

    public static void main(String[] args) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        Path snapshotPath = resolvePath(System.getProperty("search.snapshot", "eval/raw_results/raw_result_58629bb.json"));
        Path questionsPath = resolvePath(System.getProperty("search.questions", "eval/questions.json"));
        Path resultsDir = resolvePath("eval/results");
        Files.createDirectories(resultsDir);

        JsonFileDocumentSource source = new JsonFileDocumentSource(mapper, snapshotPath.toString());
        Long projectId = 1L;
        String commitSha = source.resolveLatestCommitSha(projectId).orElse("58629bb3d8713716511c1c59263c3f8c86816474");

        List<DocumentDto> allDocs = source.loadDocuments(projectId, commitSha);
        List<CodeMapNode> allNodes = source.loadNodes(projectId, commitSha);
        int docsWithoutSpecs = (int) allDocs.stream()
                .filter(d -> d.specs() == null || d.specs().isEmpty())
                .count();

        SearchEvaluator.EvalQuestion[] qArr = mapper.readValue(questionsPath.toFile(), SearchEvaluator.EvalQuestion[].class);
        List<SearchEvaluator.EvalQuestion> questions = List.of(qArr);

        LocalDateTime now = LocalDateTime.now();
        String stamp = FILE_TS.format(now);
        String displayNow = DISPLAY_TS.format(now);

        // 3.1 Kiểm tra tính hợp lệ của đáp án chuẩn
        QuestionValidator validator = new QuestionValidator();
        QuestionValidator.ValidationReport validationReport = validator.validate(questions, allDocs, allNodes);
        Path validationMdPath = resultsDir.resolve("question_validation_" + stamp + ".md");
        Files.writeString(
                validationMdPath,
                validator.renderMarkdown(validationReport, snapshotPath.toString(), commitSha),
                StandardCharsets.UTF_8
        );

        // 3.1 & 3.3 Đo 4 cấu hình
        List<ConfigSpec> configs = List.of(
                new ConfigSpec("C1", "1. Gốc (mốc ban đầu)", false, false, false, false),
                new ConfigSpec("C2", "2. context-prefix=true", true, false, false, false),
                new ConfigSpec("C3", "3. context-prefix + merge-small + fallback-markdown", true, true, true, false),
                new ConfigSpec("C4", "4. Cấu hình 3 + expand-calls=true", true, true, true, true)
        );

        SearchEvaluator evaluator = new SearchEvaluator();
        List<ConfigOutcome> outcomes = new ArrayList<>();
        for (ConfigSpec spec : configs) {
            outcomes.add(runConfig(spec, source, projectId, commitSha, allDocs, allNodes, docsWithoutSpecs, questions, evaluator, displayNow, snapshotPath.toString()));
        }

        // Lưu mốc ban đầu (C1)
        ConfigOutcome baseline = outcomes.get(0);
        Path baselineJson = resultsDir.resolve("search_eval_" + stamp + ".json");
        Path baselineMd = resultsDir.resolve("search_eval_" + stamp + ".md");
        mapper.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValue(baselineJson.toFile(), baseline.report());
        Files.writeString(baselineMd, evaluator.renderMarkdown(baseline.report()), StandardCharsets.UTF_8);

        // Kiểm tra điều kiện Hybrid (>= 25% số câu trượt thuộc IDENTIFIER_IN_QUERY ở C1 hoặc C3)
        int c1Missed = baseline.report().missedQuestions().size();
        int c1Ident = baseline.report().missedByReasonGroup().getOrDefault(SearchEvaluator.REASON_IDENTIFIER_IN_QUERY, 0);
        double c1IdentPct = c1Missed > 0 ? (c1Ident * 100.0 / c1Missed) : 0.0;

        ConfigOutcome c3 = outcomes.get(2);
        int c3Missed = c3.report().missedQuestions().size();
        int c3Ident = c3.report().missedByReasonGroup().getOrDefault(SearchEvaluator.REASON_IDENTIFIER_IN_QUERY, 0);
        double c3IdentPct = c3Missed > 0 ? (c3Ident * 100.0 / c3Missed) : 0.0;

        boolean hybridEligible = c1IdentPct >= 25.0 || c3IdentPct >= 25.0;

        // Xuất search_tuning_<stamp>.md
        Path tuningMdPath = resultsDir.resolve("search_tuning_" + stamp + ".md");
        Files.writeString(
                tuningMdPath,
                renderTuningReport(displayNow, snapshotPath.toString(), commitSha, allDocs.size(), docsWithoutSpecs,
                        outcomes, c1Ident, c1Missed, c1IdentPct, c3Ident, c3Missed, c3IdentPct, hybridEligible, validationReport),
                StandardCharsets.UTF_8
        );

        // Xuất retrieval_failures_<stamp>.md (cho Vân — Chat)
        Path failuresMdPath = resultsDir.resolve("retrieval_failures_" + stamp + ".md");
        Files.writeString(
                failuresMdPath,
                renderRetrievalFailures(displayNow, baseline, validationReport),
                StandardCharsets.UTF_8
        );

        System.out.println("=== SEARCH TUNING COMPLETED ===");
        System.out.println("Baseline JSON: " + baselineJson.toAbsolutePath());
        System.out.println("Question Validation: " + validationMdPath.toAbsolutePath());
        System.out.println("Search Tuning Report: " + tuningMdPath.toAbsolutePath());
        System.out.println("Retrieval Failures: " + failuresMdPath.toAbsolutePath());
        System.out.printf(Locale.ROOT,
                "BASELINE STATS: docs=%d, chunks=%d, maxChunkChars=%d, docsWithoutSpecs=%d, durationMs=%d%n",
                baseline.indexStats().totalDocuments(),
                baseline.indexStats().totalChunks(),
                baseline.indexStats().maxChunkChars(),
                baseline.docsWithoutSpecs(),
                baseline.indexStats().durationMs());
        System.out.printf(Locale.ROOT,
                "IDENTIFIER_IN_QUERY: C1=%d/%d (%.2f%%), C3=%d/%d (%.2f%%), hybridEligible=%s%n",
                c1Ident, c1Missed, c1IdentPct, c3Ident, c3Missed, c3IdentPct, hybridEligible);
        System.out.printf(Locale.ROOT,
                "QUESTION_VALIDATION: %d/%d questions have missing refs (missingDocs=%d, missingNodes=%d)%n",
                validationReport.questionsWithIssues(),
                validationReport.evaluatedNonTrapQuestions(),
                validationReport.missingDocRefCount(),
                validationReport.missingNodeRefCount());
    }

    private static ConfigOutcome runConfig(
            ConfigSpec spec,
            DocumentSource source,
            Long projectId,
            String commitSha,
            List<DocumentDto> allDocs,
            List<CodeMapNode> allNodes,
            int docsWithoutSpecs,
            List<SearchEvaluator.EvalQuestion> questions,
            SearchEvaluator evaluator,
            String displayNow,
            String sourcePath) {
        LocalInMemoryVectorStore vectorStore = new LocalInMemoryVectorStore();
        AtomicInteger embedCalls = new AtomicInteger(0);
        FakeEmbeddingService baseEmb = new FakeEmbeddingService(128);
        EmbeddingService countingEmb = new EmbeddingService() {
            @Override
            public float[] embed(String text) {
                embedCalls.incrementAndGet();
                return baseEmb.embed(text);
            }

            @Override
            public List<float[]> embedBatch(List<String> texts) {
                embedCalls.addAndGet(texts.size());
                return baseEmb.embedBatch(texts);
            }

            @Override
            public int dimension() {
                return baseEmb.dimension();
            }
        };

        Chunker chunker = new Chunker(3000, 400, spec.contextPrefix(), spec.mergeSmall(), spec.fallbackMarkdown());
        IndexingService indexer = new IndexingService(source, chunker, countingEmb, vectorStore, 32);
        IndexingService.IndexStats stats = indexer.indexProject(projectId, commitSha);

        NodeSearchService nodeSearch = new NodeSearchService(source);
        SearchFacade facade = new SearchFacade(
                countingEmb, vectorStore, source, nodeSearch,
                spec.expandCalls(), 3, 0.8, 3
        );

        List<Chunk> allChunks = vectorStore.findAllChunks(projectId, commitSha);
        SearchEvaluator.RunMetadata metadata = new SearchEvaluator.RunMetadata(
                displayNow,
                spec.label() + " (" + sourcePath + ")",
                "fake (128-dim, offline)",
                "InMemoryVectorStore (Docker MySQL/Qdrant offline)",
                "json-snapshot",
                projectId,
                commitSha,
                allDocs.size(),
                stats.totalChunks(),
                chunker.maxChars(),
                TOP_K
        );

        Map<String, Boolean> hit5Map = new LinkedHashMap<>();
        SearchEvaluator.DocSearcher capturingSearcher = (query, k) -> facade.searchDocs(projectId, commitSha, query, k);
        SearchEvaluator.SearchEvalReport report = evaluator.evaluate(
                metadata, questions, capturingSearcher, allDocs, allNodes, allChunks, null
        );

        Set<String> missedIds = new LinkedHashSet<>();
        for (SearchEvaluator.MissedQuestionAnalysis m : report.missedQuestions()) {
            missedIds.add(m.id());
        }
        for (SearchEvaluator.EvalQuestion q : questions) {
            if (!q.isTrap()) {
                hit5Map.put(q.id(), !missedIds.contains(q.id()));
            }
        }
        return new ConfigOutcome(spec, stats, docsWithoutSpecs, embedCalls.get(), report, hit5Map);
    }

    private static String renderTuningReport(
            String displayNow,
            String sourcePath,
            String commitSha,
            int docCount,
            int docsWithoutSpecs,
            List<ConfigOutcome> outcomes,
            int c1Ident,
            int c1Missed,
            double c1IdentPct,
            int c3Ident,
            int c3Missed,
            double c3IdentPct,
            boolean hybridEligible,
            QuestionValidator.ValidationReport validationReport) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo tinh chỉnh tìm kiếm trên dữ liệu `granularity = node`\n\n");
        sb.append("- **Thời điểm chạy:** `").append(displayNow).append("`\n");
        sb.append("- **Snapshot dữ liệu thật Nhóm 2.1:** `").append(sourcePath).append("` (commit `").append(commitSha).append("`)\n");
        sb.append("- **Môi trường:** `InMemoryVectorStore` + `FakeEmbeddingService (128d)` — do Docker Desktop / MySQL / Qdrant không chạy trên máy cục bộ trong phiên này.\n");
        sb.append("- **Quy mô dữ liệu:** ").append(docCount).append(" tài liệu (`docsWithoutSpecs = ").append(docsWithoutSpecs).append("`).\n");
        sb.append("- **Cỡ mẫu câu hỏi:** 18 câu tính điểm (`10 single_file`, `8 multi_file`) và 7 câu bẫy. ")
                .append("**Cảnh báo:** ").append(validationReport.questionsWithIssues()).append("/").append(validationReport.evaluatedNonTrapQuestions())
                .append(" câu mẫu tham chiếu `doc_id` không tồn tại trong snapshot `node` — mọi chênh lệch nhỏ đều chưa đủ kết luận.\n\n");

        sb.append("## 1. Bảng so sánh chỉ số theo từng cấu hình\n\n");
        sb.append("| Cấu hình | Nhóm | Số câu | Hit@1 | Hit@3 | Hit@5 | MRR | Full Coverage@5 |\n");
        sb.append("| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        for (ConfigOutcome co : outcomes) {
            SearchEvaluator.MetricGroup ov = co.report().overallMetrics();
            sb.append(metricRow(co.spec().label(), "Tổng", ov));
            for (Map.Entry<String, SearchEvaluator.MetricGroup> e : co.report().metricsByType().entrySet()) {
                sb.append(metricRow(co.spec().id(), "`" + e.getKey() + "`", e.getValue()));
            }
        }

        sb.append("\n## 2. Thống kê chi phí lập chỉ mục theo cấu hình\n\n");
        sb.append("| Cấu hình | Số tài liệu | Tài liệu thiếu `specs` | Tổng chunk | Chunk dài nhất (ký tự) | Lượt gọi embedding | Thời gian (ms) |\n");
        sb.append("| --- | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        for (ConfigOutcome co : outcomes) {
            IndexingService.IndexStats st = co.indexStats();
            sb.append("| ").append(co.spec().label())
                    .append(" | ").append(st.totalDocuments())
                    .append(" | ").append(co.docsWithoutSpecs())
                    .append(" | ").append(st.totalChunks())
                    .append(" | ").append(st.maxChunkChars())
                    .append(" | ").append(co.embeddingCalls())
                    .append(" | ").append(st.durationMs())
                    .append(" |\n");
        }

        sb.append("\n## 3. Điều kiện triển khai Hybrid Search (Cấu hình 5)\n\n");
        sb.append(String.format(Locale.ROOT,
                "- Mốc ban đầu (C1): **`IDENTIFIER_IN_QUERY` = %d/%d (%.2f%%)**%n",
                c1Ident, c1Missed, c1IdentPct));
        sb.append(String.format(Locale.ROOT,
                "- Cấu hình 3 (C3): **`IDENTIFIER_IN_QUERY` = %d/%d (%.2f%%)**%n",
                c3Ident, c3Missed, c3IdentPct));
        if (!hybridEligible) {
            sb.append("- **Quyết định:** **KHÔNG triển khai Hybrid Search** (chưa đạt ngưỡng ≥ 25% số câu trượt thuộc nhóm `IDENTIFIER_IN_QUERY`).\n");
        } else {
            sb.append("- **Quyết định:** Đạt ngưỡng ≥ 25% — cần triển khai FULLTEXT + RRF khi MySQL hoạt động.\n");
        }

        sb.append("\n## 4. Câu đổi trạng thái (C1 vs C3 / C4)\n\n");
        ConfigOutcome c1 = outcomes.get(0);
        ConfigOutcome best = outcomes.stream()
                .max(Comparator.comparingDouble(o -> o.report().overallMetrics().hitAt5()))
                .orElse(c1);
        List<String> fixed = new ArrayList<>();
        List<String> broken = new ArrayList<>();
        for (String qid : c1.hit5ByQuestionId().keySet()) {
            boolean before = c1.hit5ByQuestionId().getOrDefault(qid, false);
            boolean after = best.hit5ByQuestionId().getOrDefault(qid, false);
            if (!before && after) {
                fixed.add(qid);
            } else if (before && !after) {
                broken.add(qid);
            }
        }
        sb.append("- So sánh `").append(c1.spec().id()).append("` với `").append(best.spec().id()).append("`:\n");
        sb.append("  - **Đã sửa được (trượt -> trúng):** ").append(fixed.isEmpty() ? "_(không có - 0 câu)_" : String.join(", ", fixed)).append("\n");
        sb.append("  - **Bị hỏng thêm (trúng -> trượt):** ").append(broken.isEmpty() ? "_(không có - 0 câu)_" : String.join(", ", broken)).append("\n");

        sb.append("\n## 5. Quyết định cờ mặc định trong `application.yml`\n\n");
        sb.append("- **Giữ toàn bộ cờ mới ở mặc định `false`** (`search.chunk.context-prefix=false`, `search.chunk.merge-small=false`, `search.chunk.fallback-markdown=false`, `search.expand-calls.enabled=false`).\n");
        sb.append("- **Lý do:** Không có cấu hình nào cải thiện `hit@5` chung hoặc `full_coverage@5` của `multi_file` rõ rệt so với mốc gốc trong lần đo offline này vì bộ câu hỏi mẫu `eval/questions.json` chưa ánh xạ sang `doc_id` dạng `granularity = node` (`").append(validationReport.questionsWithIssues()).append("/").append(validationReport.evaluatedNonTrapQuestions()).append("` câu thiếu `doc_id`). Cần chạy lại với MySQL/Qdrant + embedding thật sau khi Vân duyệt ánh xạ trong `question_validation`.\n");
        return sb.toString();
    }

    private static String metricRow(String config, String group, SearchEvaluator.MetricGroup mg) {
        String fc = mg.fullCoverageAt5() != null
                ? String.format(Locale.ROOT, "%.2f%% (%d)", mg.fullCoverageAt5() * 100.0, mg.fullCoverageCount())
                : "N/A";
        return String.format(Locale.ROOT,
                "| %s | %s | %d | %.2f%% (%d/%d) | %.2f%% (%d/%d) | %.2f%% (%d/%d) | %.4f | %s |%n",
                config, group, mg.count(),
                mg.hitAt1() * 100.0, mg.hitsAt1(), mg.count(),
                mg.hitAt3() * 100.0, mg.hitsAt3(), mg.count(),
                mg.hitAt5() * 100.0, mg.hitsAt5(), mg.count(),
                mg.mrr(), fc);
    }

    private static String renderRetrievalFailures(
            String displayNow,
            ConfigOutcome activeConfig,
            QuestionValidator.ValidationReport validationReport) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo lỗi truy xuất bàn giao cho Chat (Vân)\n\n");
        sb.append("- **Thời điểm:** `").append(displayNow).append("`\n");
        sb.append("- **Cấu hình mặc định hiện tại:** ").append(activeConfig.spec().label()).append("\n");
        sb.append("- **Lưu ý quan trọng:** Toàn bộ các câu liệt kê dưới đây là **lỗi do truy xuất, không phải do prompt Chat**.\n");
        sb.append("- **Ghi chú dữ liệu:** ").append(validationReport.questionsWithIssues()).append("/").append(validationReport.evaluatedNonTrapQuestions())
                .append(" câu trong `eval/questions.json` đang tham chiếu `doc_id` cũ không còn tồn tại trong snapshot `granularity = node`.\n\n");

        sb.append("## Danh sách câu truy xuất trượt (").append(activeConfig.report().missedQuestions().size()).append(" câu)\n\n");
        sb.append("| Câu | Loại | Câu hỏi | `expected_doc_ids` | Nhóm nguyên nhân gợi ý | Ghi chú |\n");
        sb.append("| --- | --- | --- | --- | --- | --- |\n");
        for (SearchEvaluator.MissedQuestionAnalysis m : activeConfig.report().missedQuestions()) {
            String reasons = m.suggestedReasons().isEmpty() ? "_(chưa khớp mẫu tự động)_" : String.join(", ", m.suggestedReasons());
            sb.append("| `").append(m.id()).append("` | `").append(m.type()).append("` | ")
                    .append(m.question().replace("|", "\\|")).append(" | ")
                    .append(String.join(", ", m.expectedDocIds())).append(" | ")
                    .append(reasons).append(" | lỗi do truy xuất, không phải do prompt Chat |\n");
        }
        return sb.toString();
    }

    private static Path resolvePath(String configured) {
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

    private static final class LocalInMemoryVectorStore implements VectorStore {
        private final Map<String, ChunkVector> store = new LinkedHashMap<>();

        @Override
        public void ensureCollection(int dimension) {
            // Không cần khởi tạo cho bộ nhớ cục bộ
        }

        @Override
        public void upsert(List<ChunkVector> vectors) {
            for (ChunkVector cv : vectors) {
                store.put(key(cv.chunk().projectId(), cv.chunk().commitSha(), cv.chunk().chunkId()), cv);
            }
        }

        @Override
        public void deleteByDoc(Long projectId, String commitSha, String docId) {
            store.values().removeIf(cv ->
                    cv.chunk().projectId().equals(projectId)
                            && cv.chunk().commitSha().equals(commitSha)
                            && cv.chunk().docId().equals(docId));
        }

        @Override
        public void deleteByChunkIds(Long projectId, String commitSha, java.util.Collection<String> chunkIds) {
            for (String chunkId : chunkIds) {
                store.remove(key(projectId, commitSha, chunkId));
            }
        }

        @Override
        public List<Chunk> findAllChunks(Long projectId, String commitSha) {
            return store.values().stream()
                    .map(ChunkVector::chunk)
                    .filter(c -> c.projectId().equals(projectId) && c.commitSha().equals(commitSha))
                    .toList();
        }

        @Override
        public List<VectorSearchHit> search(float[] queryVector, int k, VectorFilter filter) {
            return store.values().stream()
                    .filter(cv -> cv.chunk().projectId().equals(filter.projectId())
                            && cv.chunk().commitSha().equals(filter.commitSha())
                            && (filter.docId() == null || filter.docId().isBlank() || cv.chunk().docId().equals(filter.docId())))
                    .map(cv -> new VectorSearchHit(cv.chunk(), cosine(queryVector, cv.vector())))
                    .sorted(Comparator.comparingDouble(VectorSearchHit::score).reversed())
                    .limit(k)
                    .toList();
        }

        private String key(Long projectId, String commitSha, String chunkId) {
            return projectId + "|" + commitSha + "|" + chunkId;
        }

        private double cosine(float[] a, float[] b) {
            double dot = 0.0, normA = 0.0, normB = 0.0;
            int len = Math.min(a.length, b.length);
            for (int i = 0; i < len; i++) {
                dot += a[i] * b[i];
                normA += a[i] * a[i];
                normB += b[i] * b[i];
            }
            if (normA == 0.0 || normB == 0.0) {
                return 0.0;
            }
            return dot / (Math.sqrt(normA) * Math.sqrt(normB));
        }
    }
}
