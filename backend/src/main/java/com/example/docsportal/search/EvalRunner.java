package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Trình chạy đánh giá chất lượng tìm kiếm tài liệu trên bộ 25 câu hỏi {@code eval/questions.json},
 * xuất báo cáo {@code eval/results/search_eval_<ngày-giờ>.md} và {@code .json}.
 * Kích hoạt bằng Spring profile {@code eval}: {@code --spring.profiles.active=eval}.
 */
@Component
@Profile("eval")
public class EvalRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);
    private static final int TOP_K = 5;

    private final ObjectMapper objectMapper;
    private final DocumentSource documentSource;
    private final IndexingService indexingService;
    private final SearchFacade searchFacade;
    private final VectorStore vectorStore;
    private final Chunker chunker;
    private final String questionsPath;
    private final String resultsDir;
    private final String searchSource;
    private final Long configuredProjectId;
    private final String configuredCommitSha;
    private final String embeddingProvider;
    private final String embeddingModel;

    public EvalRunner(
            ObjectMapper objectMapper,
            DocumentSource documentSource,
            IndexingService indexingService,
            SearchFacade searchFacade,
            VectorStore vectorStore,
            Chunker chunker,
            @Value("${search.eval.questions-path:eval/questions.json}") String questionsPath,
            @Value("${search.eval.results-dir:eval/results}") String resultsDir,
            @Value("${search.source:db}") String searchSource,
            @Value("${search.eval.project-id:1}") Long configuredProjectId,
            @Value("${search.eval.commit-sha:}") String configuredCommitSha,
            @Value("${embedding.provider:fake}") String embeddingProvider,
            @Value("${embedding.model:bge-m3}") String embeddingModel
    ) {
        this.objectMapper = objectMapper;
        this.documentSource = documentSource;
        this.indexingService = indexingService;
        this.searchFacade = searchFacade;
        this.vectorStore = vectorStore;
        this.chunker = chunker;
        this.questionsPath = questionsPath;
        this.resultsDir = resultsDir;
        this.searchSource = searchSource;
        this.configuredProjectId = configuredProjectId != null ? configuredProjectId : 1L;
        this.configuredCommitSha = configuredCommitSha;
        this.embeddingProvider = embeddingProvider;
        this.embeddingModel = embeddingModel;
    }

    /**
     * Giữ lại lớp cũ và đánh dấu {@link Deprecated} để tương thích ngược với {@code ChatCliRunner}.
     * Code mới sử dụng {@link SearchEvaluator.EvalQuestion}.
     */
    @Deprecated
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EvalQuestion(
            @JsonProperty("id") String id,
            @JsonProperty("type") String type,
            @JsonProperty("question") String question,
            @JsonProperty("expected_doc_id") String expectedDocId,
            @JsonProperty("expected_doc_ids") List<String> expectedDocIds,
            @JsonProperty("expected_spec_key_contains") List<String> expectedSpecKeyContains
    ) {
    }

    @Override
    public void run(String... args) throws Exception {
        Long projectId = configuredProjectId;
        String commitSha = resolveCommitSha(projectId);

        IndexingService.IndexStats indexStats = indexingService.indexProject(projectId, commitSha);
        log.info("Eval lập chỉ mục hoàn tất [project={}, commit={}]: {} tài liệu, {} chunks (mới={}, đổi={}, bỏ qua={}, xóa={}).",
                projectId,
                commitSha,
                indexStats.indexedDocuments(),
                indexStats.totalChunks(),
                indexStats.newChunks(),
                indexStats.changedChunks(),
                indexStats.skippedChunks(),
                indexStats.deletedChunks());

        List<DocumentDto> allDocuments = documentSource.loadDocuments(projectId, commitSha);
        List<CodeMapNode> allNodes = documentSource.loadNodes(projectId, commitSha);
        List<Chunk> allIndexedChunks = vectorStore.findAllChunks(projectId, commitSha);

        List<SearchEvaluator.EvalQuestion> questions = loadQuestions();
        boolean hasSampleMarker = questions.stream().anyMatch(SearchEvaluator.EvalQuestion::isSampleQuestion);
        String questionSourceLabel = hasSampleMarker
                ? "CÂU MẪU (giữ nguyên bộ 25 câu mẫu từ eval/questions.json do chưa có bộ câu hỏi thật cho dự án mới)"
                : "BỘ CÂU HỎI THẬT (" + questions.size() + " câu từ eval/questions.json)";

        Path resolvedResultsDir = resolvePath(resultsDir);
        SearchEvaluator.PreviousEvalSummary previousRun = loadLatestPreviousReport(resolvedResultsDir);

        String nowDisplay = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(LocalDateTime.now());
        String vectorDbLabel = (vectorStore instanceof QdrantVectorStore qvs)
                ? "Qdrant (collection: " + qvs.collectionName() + ")"
                : vectorStore.getClass().getSimpleName();
        String embLabel = embeddingProvider + " (" + embeddingModel + ")";

        SearchEvaluator.RunMetadata metadata = new SearchEvaluator.RunMetadata(
                nowDisplay,
                questionSourceLabel,
                embLabel,
                vectorDbLabel,
                searchSource,
                projectId,
                commitSha,
                allDocuments.size(),
                indexStats.totalChunks(),
                chunker.maxChars(),
                TOP_K
        );

        SearchEvaluator evaluator = new SearchEvaluator();
        SearchEvaluator.SearchEvalReport report = evaluator.evaluate(
                metadata,
                questions,
                (query, k) -> searchFacade.searchDocs(projectId, commitSha, query, k),
                allDocuments,
                allNodes,
                allIndexedChunks,
                previousRun
        );

        writeReports(resolvedResultsDir, evaluator, report);

        if (!questions.isEmpty()) {
            String sampleQ = "Hệ thống trả về mã lỗi HTTP nào khi thông tin không hợp lệ hoặc thiếu quyền?";
            List<DocHit> sampleHits = searchFacade.searchDocs(projectId, commitSha, sampleQ, TOP_K);
            String formatted = searchFacade.formatContext(sampleHits, 1600);
            log.info("Mẫu formatContext (maxChars=1600) cho câu hỏi '{}':\n{}", sampleQ, formatted);
        }
    }

    private String resolveCommitSha(Long projectId) {
        if (configuredCommitSha != null && !configuredCommitSha.isBlank()) {
            return configuredCommitSha.trim();
        }
        return documentSource.resolveLatestCommitSha(projectId)
                .orElse("a1b2c3d4e5f678901234567890abcdef12345678");
    }

    private List<SearchEvaluator.EvalQuestion> loadQuestions() throws IOException {
        Path path = resolvePath(questionsPath);
        SearchEvaluator.EvalQuestion[] arr = objectMapper.readValue(path.toFile(), SearchEvaluator.EvalQuestion[].class);
        return List.of(arr);
    }

    private SearchEvaluator.PreviousEvalSummary loadLatestPreviousReport(Path dir) {
        if (!Files.isDirectory(dir)) {
            return null;
        }
        try (Stream<Path> files = Files.list(dir)) {
            Optional<Path> latestJson = files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .max(Comparator.comparingLong(p -> {
                        try {
                            return Files.getLastModifiedTime(p).toMillis();
                        } catch (IOException e) {
                            return 0L;
                        }
                    }));

            if (latestJson.isEmpty()) {
                return null;
            }
            Path p = latestJson.get();
            JsonNode root = objectMapper.readTree(p.toFile());
            String fileName = p.getFileName().toString();

            // Định dạng mới search_eval_*.json
            if (root.has("metadata") && root.has("overallMetrics")) {
                JsonNode meta = root.path("metadata");
                JsonNode overall = root.path("overallMetrics");
                return new SearchEvaluator.PreviousEvalSummary(
                        fileName,
                        meta.path("documentCount").asInt(0),
                        meta.hasNonNull("chunkCount") ? meta.path("chunkCount").asInt() : null,
                        meta.path("embeddingModel").asText("unknown"),
                        overall.hasNonNull("hitAt1") ? overall.path("hitAt1").asDouble() : null,
                        overall.hasNonNull("hitAt3") ? overall.path("hitAt3").asDouble() : null,
                        overall.hasNonNull("hitAt5") ? overall.path("hitAt5").asDouble() : null,
                        overall.hasNonNull("mrr") ? overall.path("mrr").asDouble() : null,
                        overall.hasNonNull("fullCoverageAt5") ? overall.path("fullCoverageAt5").asDouble() : null
                );
            }

            // Định dạng tuần trước hit_rate_*.json
            return new SearchEvaluator.PreviousEvalSummary(
                    fileName,
                    root.path("documentCount").asInt(0),
                    null,
                    root.path("embeddingInfo").asText("unknown"),
                    null,
                    null,
                    root.hasNonNull("overallHitRate") ? root.path("overallHitRate").asDouble() : null,
                    null,
                    null
            );
        } catch (Exception ex) {
            log.warn("Không thể đọc báo cáo lần đo trước trong '{}': {}", dir, ex.getMessage());
            return null;
        }
    }

    private void writeReports(
            Path dir,
            SearchEvaluator evaluator,
            SearchEvaluator.SearchEvalReport report
    ) throws IOException {
        Files.createDirectories(dir);
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now());
        Path mdPath = dir.resolve("search_eval_" + stamp + ".md");
        Path jsonPath = dir.resolve("search_eval_" + stamp + ".json");

        ObjectMapper prettyMapper = objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
        prettyMapper.writeValue(jsonPath.toFile(), report);

        String md = evaluator.renderMarkdown(report);
        Files.writeString(mdPath, md);
        log.info("Đã xuất báo cáo đánh giá tìm kiếm:\n- Markdown: {}\n- JSON: {}",
                mdPath.toAbsolutePath(), jsonPath.toAbsolutePath());
        System.out.println(md);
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
