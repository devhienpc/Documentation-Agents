package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.search.Chunker;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.EvalRunner;
import com.example.docsportal.search.FakeEmbeddingService;
import com.example.docsportal.search.InMemoryVectorStore;
import com.example.docsportal.search.IndexingService;
import com.example.docsportal.search.JsonFileDocumentSource;
import com.example.docsportal.search.NodeSearchService;
import com.example.docsportal.search.SearchFacade;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Chạy đánh giá thực tế v1/v2/v3 trên bộ 25 câu hỏi eval/questions.json bằng Gemini API thật,
 * sử dụng mock-2.1/result_1.json và mã nguồn thật của TodoAppCloud@58629bb3d8713716511c1c59263c3f8c86816474.
 * Chỉ chạy khi truyền -DrunLiveEval=true và biến môi trường LLM_API_KEY.
 */
@EnabledIfSystemProperty(named = "runLiveEval", matches = "true")
class ChatV3LiveEvalTest {

    private static final Long PROJECT_ID = 1L;
    private static final String COMMIT_SHA = "58629bb3d8713716511c1c59263c3f8c86816474";
    private static final String REPO_URL = "https://github.com/LeMinhSang2k5/TodoAppCloud";
    private static final long SLEEP_MS = 1200L;

    @Test
    void runLiveV1V2V3EvalAndWriteReport() throws Exception {
        String apiKey = System.getProperty("llm.api.key", System.getenv("LLM_API_KEY"));
        String model = System.getProperty("llm.model", GeminiLLMClient.DEFAULT_GEMINI_MODEL);
        String repoDirStr = System.getProperty("eval.repo.dir");
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Thiếu -Dllm.api.key hoặc LLM_API_KEY");
        }
        if (repoDirStr == null || repoDirStr.isBlank()) {
            throw new IllegalStateException("Thiếu -Deval.repo.dir");
        }
        Path repoDir = Path.of(repoDirStr);
        ObjectMapper mapper = new ObjectMapper();

        JsonFileDocumentSource docSource = new JsonFileDocumentSource(mapper, "../mock-2.1/result_1.json");
        FakeEmbeddingService embeddingService = new FakeEmbeddingService(128);
        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        Chunker chunker = new Chunker(3000);
        IndexingService indexingService = new IndexingService(docSource, chunker, embeddingService, vectorStore);
        indexingService.indexProject(PROJECT_ID, COMMIT_SHA);

        DocSearchService docSearchService = new DocSearchService(embeddingService, vectorStore, docSource);
        NodeSearchService nodeSearchService = new NodeSearchService(docSource);
        SearchFacade searchFacade = new SearchFacade(embeddingService, vectorStore, docSource, nodeSearchService);
        SourceFileRepository sourceRepo = diskSourceRepo(repoDir);
        ChatToolsService toolsService = new ChatToolsService(docSearchService, docSource, sourceRepo);
        CitationVerifier verifier = new CitationVerifier(sourceRepo);
        GeminiLLMClient llmClient = new GeminiLLMClient(mapper, apiKey, model);

        ChatAgentService chatAgentService = new ChatAgentService(
                llmClient, docSearchService, searchFacade, sourceRepo, docSource,
                indexingService, mapper, toolsService, verifier
        );
        ChatCliRunner cliRunner = new ChatCliRunner(indexingService, chatAgentService, verifier, sourceRepo, mapper);

        Path qPath = Path.of("../eval/questions.json");
        Path outPath = Path.of("../eval/results_v3.md");
        EvalRunner.EvalQuestion[] qs = mapper.readValue(qPath.toFile(), EvalRunner.EvalQuestion[].class);

        boolean retryOnly = Boolean.parseBoolean(System.getProperty("eval.retry.only", "false"));
        List<ChatCliRunner.Row> v1Rows;
        List<ChatCliRunner.Row> v2Rows;
        List<ChatCliRunner.Row> v3Rows;
        if (retryOnly && Files.exists(outPath)) {
            var existing = parseExistingReport(Files.readString(outPath, StandardCharsets.UTF_8), qs);
            v1Rows = retryFailed("v1", qs, existing.get("v1"), chatAgentService, cliRunner);
            v2Rows = retryFailed("v2", qs, existing.get("v2"), chatAgentService, cliRunner);
            v3Rows = retryFailed("v3", qs, existing.get("v3"), chatAgentService, cliRunner);
        } else {
            v1Rows = evalVersion("v1", qs, chatAgentService, cliRunner);
            v2Rows = evalVersion("v2", qs, chatAgentService, cliRunner);
            v3Rows = evalVersion("v3", qs, chatAgentService, cliRunner);
        }

        String report = cliRunner.buildV3Report(COMMIT_SHA, qs.length, v1Rows, v2Rows, v3Rows);
        Files.writeString(outPath, report, StandardCharsets.UTF_8);

        ChatCliRunner.Summary s1 = ChatCliRunner.summarize("v1", v1Rows);
        ChatCliRunner.Summary s2 = ChatCliRunner.summarize("v2", v2Rows);
        ChatCliRunner.Summary s3 = ChatCliRunner.summarize("v3", v3Rows);
        System.out.println("=== EVAL V3 DONE ===");
        System.out.printf("v1: single=%d/%d multi=%d/%d cit=%d/%d trap=%d/%d tools=%d tokens=%d%n",
                s1.singleCorrect(), s1.singleTotal(), s1.multiCorrect(), s1.multiTotal(),
                s1.citValid(), s1.citTotal(), s1.trapCorrect(), s1.trapTotal(), s1.totalToolCalls(), s1.totalTokens());
        System.out.printf("v2: single=%d/%d multi=%d/%d cit=%d/%d trap=%d/%d tools=%d tokens=%d%n",
                s2.singleCorrect(), s2.singleTotal(), s2.multiCorrect(), s2.multiTotal(),
                s2.citValid(), s2.citTotal(), s2.trapCorrect(), s2.trapTotal(), s2.totalToolCalls(), s2.totalTokens());
        System.out.printf("v3: single=%d/%d multi=%d/%d cit=%d/%d trap=%d/%d tools=%d tokens=%d%n",
                s3.singleCorrect(), s3.singleTotal(), s3.multiCorrect(), s3.multiTotal(),
                s3.citValid(), s3.citTotal(), s3.trapCorrect(), s3.trapTotal(), s3.totalToolCalls(), s3.totalTokens());
    }

    private List<ChatCliRunner.Row> retryFailed(
            String version,
            EvalRunner.EvalQuestion[] qs,
            List<ChatCliRunner.Row> prev,
            ChatAgentService chatAgentService,
            ChatCliRunner cliRunner
    ) throws Exception {
        List<ChatCliRunner.Row> out = new ArrayList<>();
        for (int i = 0; i < qs.length; i++) {
            EvalRunner.EvalQuestion q = qs[i];
            ChatCliRunner.Row old = (prev != null && i < prev.size()) ? prev.get(i) : null;
            boolean isNetworkError = old == null
                    || (old.tokensUsed() == 0 && old.answer() != null && old.answer().startsWith("LỖI:"));
            if (!isNetworkError) {
                out.add(old);
                continue;
            }
            ChatAgentService.ChatResponse res;
            try {
                res = chatAgentService.ask(PROJECT_ID, REPO_URL, COMMIT_SHA, q.question(), version);
            } catch (Exception e) {
                res = new ChatAgentService.ChatResponse("LỖI: " + e.getMessage(), List.of(), false,
                        null, version, chatAgentService.getModelName(), 0, 0);
            }
            ChatCliRunner.Row row = cliRunner.toRow(q, version, COMMIT_SHA, res);
            out.add(row);
            System.out.printf("[RETRY %s %s %s] ok=%s found=%s cit=%d/%d tools=%d tokens=%d%n",
                    version, q.id(), q.type(), row.correct(), row.found(),
                    row.citationsValid(), row.citationsReturned(), row.toolCalls(), row.tokensUsed());
            Thread.sleep(3000L);
        }
        return out;
    }

    private static java.util.Map<String, List<ChatCliRunner.Row>> parseExistingReport(
            String md, EvalRunner.EvalQuestion[] qs
    ) {
        java.util.Map<String, String> answers = new java.util.LinkedHashMap<>();
        java.util.regex.Matcher dm = java.util.regex.Pattern.compile(
                "<details><summary>\\[(v\\d+) (q\\d+) - [^\\]]+\\][^<]*</summary>\\R\\R(.*?)\\R\\R</details>",
                java.util.regex.Pattern.DOTALL
        ).matcher(md);
        while (dm.find()) {
            answers.put(dm.group(1) + ":" + dm.group(2), dm.group(3).trim());
        }
        java.util.Map<String, String> qText = new java.util.LinkedHashMap<>();
        for (EvalRunner.EvalQuestion q : qs) qText.put(q.id(), q.question());

        java.util.Map<String, List<ChatCliRunner.Row>> byVersion = new java.util.LinkedHashMap<>();
        byVersion.put("v1", new ArrayList<>());
        byVersion.put("v2", new ArrayList<>());
        byVersion.put("v3", new ArrayList<>());

        java.util.regex.Pattern rowPat = java.util.regex.Pattern.compile(
                "^\\|\\s*(q\\d+)\\s*\\|\\s*([^|]+?)\\s*\\|\\s*(v\\d+)\\s*\\|\\s*`([^`]+)`\\s*\\|\\s*(\\d+)\\s*\\|\\s*(\\d+)\\s*\\|\\s*(true|false)\\s*\\|\\s*(\\d+)/(\\d+)\\s*\\|\\s*([^|]+?)\\s*\\|\\s*([^|]*?)\\s*\\|$"
        );
        for (String line : md.split("\\R")) {
            java.util.regex.Matcher m = rowPat.matcher(line.trim());
            if (!m.matches()) continue;
            String id = m.group(1);
            String type = m.group(2);
            String ver = m.group(3);
            String model = m.group(4);
            int tools = Integer.parseInt(m.group(5));
            int tokens = Integer.parseInt(m.group(6));
            boolean found = Boolean.parseBoolean(m.group(7));
            int citValid = Integer.parseInt(m.group(8));
            int citRet = Integer.parseInt(m.group(9));
            boolean correct = m.group(10).contains("✅");
            String warn = m.group(11).isBlank() ? null : m.group(11);
            String ans = answers.getOrDefault(ver + ":" + id, "");
            byVersion.get(ver).add(new ChatCliRunner.Row(
                    id, type, qText.getOrDefault(id, ""), ver, model, tools, tokens,
                    found, citRet, citValid, 0, correct, warn, ans
            ));
        }
        return byVersion;
    }

    private List<ChatCliRunner.Row> evalVersion(
            String version,
            EvalRunner.EvalQuestion[] qs,
            ChatAgentService chatAgentService,
            ChatCliRunner cliRunner
    ) throws Exception {
        List<ChatCliRunner.Row> rows = new ArrayList<>();
        for (int i = 0; i < qs.length; i++) {
            EvalRunner.EvalQuestion q = qs[i];
            ChatAgentService.ChatResponse res;
            try {
                res = chatAgentService.ask(PROJECT_ID, REPO_URL, COMMIT_SHA, q.question(), version);
            } catch (Exception e) {
                res = new ChatAgentService.ChatResponse("LỖI: " + e.getMessage(), List.of(), false,
                        null, version, chatAgentService.getModelName(), 0, 0);
            }
            ChatCliRunner.Row row = cliRunner.toRow(q, version, COMMIT_SHA, res);
            rows.add(row);
            System.out.printf("[%s %s %s] ok=%s found=%s cit=%d/%d tools=%d tokens=%d%n",
                    version, q.id(), q.type(), row.correct(), row.found(),
                    row.citationsValid(), row.citationsReturned(), row.toolCalls(), row.tokensUsed());
            if (i < qs.length - 1) {
                Thread.sleep(SLEEP_MS);
            }
        }
        return rows;
    }

    private static SourceFileRepository diskSourceRepo(Path repoDir) {
        return new SourceFileRepository(null) {
            @Override
            public Optional<StoredSourceFile> findFileContent(long projectId, String commitSha, String filePath) {
                if (!COMMIT_SHA.equals(commitSha) || filePath == null || filePath.isBlank()) {
                    return Optional.empty();
                }
                Path p = repoDir.resolve(filePath).normalize();
                if (!p.startsWith(repoDir) || !Files.isRegularFile(p)) {
                    return Optional.empty();
                }
                try {
                    String content = Files.readString(p, StandardCharsets.UTF_8);
                    int lines = content.replace("\r\n", "\n").split("\n", -1).length;
                    return Optional.of(new StoredSourceFile(content, lines));
                } catch (IOException e) {
                    return Optional.empty();
                }
            }

            @Override
            public Optional<String> findLatestCommitShaByProjectId(long projectId) {
                return Optional.of(COMMIT_SHA);
            }

            @Override
            public List<SourceFileHit> searchContent(long projectId, String commitSha, String keyword, int limit) {
                if (!COMMIT_SHA.equals(commitSha) || keyword == null || keyword.isBlank()) {
                    return List.of();
                }
                String needle = keyword.toLowerCase();
                List<SourceFileHit> hits = new ArrayList<>();
                try (Stream<Path> stream = Files.walk(repoDir)) {
                    for (Path p : (Iterable<Path>) stream.filter(Files::isRegularFile)::iterator) {
                        if (hits.size() >= limit) break;
                        String rel = repoDir.relativize(p).toString().replace('\\', '/');
                        if (rel.startsWith(".git/") || rel.startsWith("node_modules/") || rel.endsWith(".png") || rel.endsWith(".ico")) {
                            continue;
                        }
                        try {
                            String content = Files.readString(p, StandardCharsets.UTF_8);
                            if (content.toLowerCase().contains(needle)) {
                                int lines = content.replace("\r\n", "\n").split("\n", -1).length;
                                hits.add(new SourceFileHit(rel, content, lines));
                            }
                        } catch (IOException ignored) {}
                    }
                } catch (IOException ignored) {}
                return hits;
            }
        };
    }
}
