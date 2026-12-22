package com.example.docsportal.eval;

import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.LlmDriftClassifier;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Trình chạy đánh giá bộ phân loại Doc-Drift từ dòng lệnh.
 * Kích hoạt bằng Spring profile {@code drift-eval}: {@code --spring.profiles.active=drift-eval}.
 */
@Component
@Profile("drift-eval")
public class DriftEvalRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DriftEvalRunner.class);
    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final DateTimeFormatter DISPLAY_TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ObjectMapper objectMapper;
    private final LlmDriftClassifier classifier;
    private final int repeats;
    private final double temperature;
    private final String sampleJsonPath;
    private final String resultsDir;

    public DriftEvalRunner(
            ObjectMapper objectMapper,
            LlmDriftClassifier classifier,
            @Value("${eval.repeats:1}") int repeats,
            @Value("${drift.temperature:0.0}") double temperature,
            @Value("${search.sample-json:mock-2.1/result_1.json}") String sampleJsonPath,
            @Value("${search.eval.results-dir:eval/results}") String resultsDir
    ) {
        this.objectMapper = objectMapper;
        this.classifier = classifier;
        this.repeats = repeats;
        this.temperature = temperature;
        this.sampleJsonPath = sampleJsonPath;
        this.resultsDir = resultsDir;
    }

    @Override
    public void run(String... args) throws Exception {
        String split = firstNonBlank(
                System.getProperty("eval.split"),
                System.getenv("EVAL_SPLIT"),
                "all"
        ).toLowerCase(java.util.Locale.ROOT);

        String datasetPath = resolveDatasetPath(split);
        Path casesPath = resolvePath(datasetPath);

        boolean usingSampleCases = false;

        if ("all".equals(split) && !Files.isRegularFile(casesPath)) {
            casesPath = resolvePath("eval/drift_cases.sample.json");
            usingSampleCases = true;
        }

        if (!Files.isRegularFile(casesPath)) {
            throw new IllegalStateException(
                    "Không tìm thấy dataset: " + casesPath
            );
        }

        log.info("Drift evaluation split: {}, dataset: {}",
                split, casesPath);

        List<DriftCase> driftCases = objectMapper.readValue(
                casesPath.toFile(),
                new TypeReference<List<DriftCase>>() {}
        );

        JobResult snapshot = objectMapper.readValue(resolvePath(sampleJsonPath).toFile(), JobResult.class);
        List<CodeMapNode> allNodes = snapshot.codeMap() != null ? snapshot.codeMap() : List.of();
        List<DocumentDto> allDocs = snapshot.documents() != null ? snapshot.documents() : List.of();

        EvalDriftInputBuilder inputBuilder = new EvalDriftInputBuilder();
        List<DriftEvaluator.CaseInputPair> pairs = new ArrayList<>(driftCases.size());
        for (DriftCase dc : driftCases) {
            Path patchFile = resolvePath("eval/patches/" + dc.caseId() + ".patch");
            if (!Files.isRegularFile(patchFile)) {
                throw new IllegalStateException("Không tìm thấy file patch cho ca '" + dc.caseId() + "': " + patchFile);
            }
            String patch = Files.readString(patchFile, StandardCharsets.UTF_8);
            DriftInput input = inputBuilder.build("1", dc, patch, allNodes, allDocs);
            pairs.add(new DriftEvaluator.CaseInputPair(dc, input));
        }

        LocalDateTime now = LocalDateTime.now();
        DriftEvaluator evaluator = new DriftEvaluator();
        DriftEvaluator.DriftEvalReport report = evaluator.evaluate(
                DISPLAY_TS.format(now),
                classifier,
                pairs,
                repeats,
                temperature,
                usingSampleCases,
                true
        );

        Path outDir = resolvePath(resultsDir);
        Files.createDirectories(outDir);
        String stamp = FILE_TS.format(now);
        String reportPrefix = "drift_eval_" + split + "_" + stamp;
        Path mdPath = outDir.resolve(reportPrefix + ".md");
        Path jsonPath = outDir.resolve(reportPrefix + ".json");

        Files.writeString(mdPath, evaluator.renderMarkdown(report), StandardCharsets.UTF_8);
        objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValue(jsonPath.toFile(), report);

        log.info("Đã xuất báo cáo Doc-Drift: {} và {}", mdPath, jsonPath);

        if (!pairs.isEmpty()) {
            DriftEvaluator.CaseInputPair first = pairs.get(0);
            DriftInput sampleIn = first.input();
            String builtPrompt = classifier.buildUserPrompt(sampleIn);
            var sampleResult = classifier.classify(sampleIn);
            System.out.println("=== SAMPLE_DRIFT_CASE_ID: " + first.driftCase().caseId() + " ===");
            System.out.println("=== SAMPLE_DRIFT_RESULT ===");
            System.out.println(objectMapper.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(sampleResult));
            System.out.println("=== SAMPLE_BUILT_USER_PROMPT ===");
            System.out.println(builtPrompt);
        }
        System.out.println("=== INCONSISTENT_CASES_COUNT: " + report.inconsistentCasesCount() + "/" + report.evaluatedCasesCount() + " ===");
    }

    /**
     * Chạy độc lập không cần khởi động toàn bộ Spring Web/DB context.
     */
    public static void main(String[] args) throws Exception {
        java.util.Map<String, String> env = loadDotEnv();
        String apiKey = firstNonBlank(System.getenv("LLM_API_KEY"), env.get("LLM_API_KEY"), "");
        String model = firstNonBlank(System.getenv("LLM_MODEL"), env.get("LLM_MODEL"),
                com.example.docsportal.ai.GeminiLLMClient.DEFAULT_GEMINI_MODEL);
        int repeats = Integer.parseInt(firstNonBlank(System.getProperty("eval.repeats"), System.getenv("EVAL_REPEATS"), "1"));
        double temperature = Double.parseDouble(firstNonBlank(System.getProperty("drift.temperature"), "0.0"));

        ObjectMapper mapper = new ObjectMapper();
        com.example.docsportal.ai.LLMClient llmClient = new com.example.docsportal.ai.GeminiLLMClient(mapper, apiKey, model);
        LlmDriftClassifier classifier = new LlmDriftClassifier(
                llmClient, mapper, "drift_v2", temperature, 6000, 20000, 4000, true
        );
        String snapshotPath = firstNonBlank(
                System.getProperty("search.sample-json"),
                System.getenv("EVAL_SNAPSHOT"),
                "mock-2.1/result_1.json"
        );

        DriftEvalRunner runner = new DriftEvalRunner(
                mapper, classifier, repeats, temperature,
                snapshotPath, "eval/results"
        );
        runner.run(args);
    }

    private static java.util.Map<String, String> loadDotEnv() {
        java.util.Map<String, String> map = new java.util.LinkedHashMap<>();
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
                            String k = t.substring(0, eq).trim();
                            String v = t.substring(eq + 1).trim();
                            if ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'"))) {
                                v = v.substring(1, v.length() - 1);
                            }
                            map.put(k, v);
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

    static String resolveDatasetPath(String split) {
        return switch (split) {
            case "dev" -> "eval/drift_cases_dev.json";
            case "test" -> "eval/drift_cases_test.json";
            case "all" -> "eval/drift_cases.json";
            default -> throw new IllegalArgumentException(
                    "eval.split must be dev, test or all"
            );
        };
    }

    private static Path resolvePath(String rawPath) throws IOException {
        Path direct = Path.of(rawPath);
        if (Files.exists(direct)) {
            return direct;
        }
        Path parent = Path.of("..").resolve(rawPath).normalize();
        if (Files.exists(parent)) {
            return parent;
        }
        return direct;
    }
}
