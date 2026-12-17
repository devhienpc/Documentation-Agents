package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SearchExpandCallsTest {

    @Test
    void oldDocHitConstructorDefaultsExpandedFalse() {
        DocHit hit = new DocHit(
                "doc-1#0#0", "doc-1", "Doc 1", "a.md", "Mục đích", "text", 0.9, List.of()
        );
        assertFalse(hit.expanded());
    }

    @Test
    void expandCallsFollowsResolvedBidirectionalAndRespectsLimitsAndScope() {
        Long projectId = 1L;
        String commitSha = "sha-1";
        Long otherProjectId = 2L;
        String otherCommitSha = "sha-other";

        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("fn_login", "login", "auth.js", 1, 20, List.of("fn_sign_token", "fn_unresolved")),
                new CodeMapNode("fn_sign_token", "signToken", "jwt.js", 10, 30, List.of()),
                new CodeMapNode("fn_caller_ctrl", "authController", "ctrl.js", 5, 25, List.of("fn_login")),
                new CodeMapNode("fn_deep", "deepHelper", "deep.js", 1, 10, List.of())
        );

        List<DocumentDto> docs = List.of(
                new DocumentDto("doc-login", "Login", "auth.md", "", "", List.of("fn_login"),
                        List.of(new SpecItem("Mục đích", "Xử lý đăng nhập người dùng và kiểm tra mật khẩu"))),
                new DocumentDto("doc-jwt", "JWT", "jwt.md", "", "", List.of("fn_sign_token"),
                        List.of(new SpecItem("Mục đích", "Ký JWT token cho phiên đăng nhập"))),
                new DocumentDto("doc-ctrl", "Controller", "ctrl.md", "", "", List.of("fn_caller_ctrl"),
                        List.of(new SpecItem("Mục đích", "Tiếp nhận request HTTP đăng nhập"))),
                new DocumentDto("doc-unresolved", "Ghost", "ghost.md", "", "", List.of("fn_unresolved"),
                        List.of(new SpecItem("Mục đích", "Tài liệu không nên được mở rộng vì call chưa resolved"))),
                new DocumentDto("doc-other", "Other", "other.md", "", "", List.of("fn_sign_token"),
                        List.of(new SpecItem("Mục đích", "Tài liệu khác project hoặc commit")))
        );

        Map<String, List<CallRef>> callsMap = Map.of(
                "fn_login", List.of(
                        new CallRef("fn_sign_token", "signToken", true),
                        new CallRef("fn_unresolved", null, false)
                ),
                "fn_caller_ctrl", List.of(
                        new CallRef("fn_login", "login", true)
                ),
                "fn_sign_token", List.of(
                        new CallRef("fn_deep", "deepHelper", true)
                )
        );

        DocumentSource source = new DocumentSource() {
            @Override
            public List<DocumentDto> loadDocuments(Long pid, String sha) {
                if (projectId.equals(pid) && commitSha.equals(sha)) {
                    return docs.subList(0, 4);
                }
                return List.of(docs.get(4));
            }

            @Override
            public List<CodeMapNode> loadNodes(Long pid, String sha) {
                if (projectId.equals(pid) && commitSha.equals(sha)) {
                    return nodes;
                }
                return List.of();
            }

            @Override
            public Map<String, List<CallRef>> loadNodeCalls(Long pid, String sha) {
                if (projectId.equals(pid) && commitSha.equals(sha)) {
                    return callsMap;
                }
                return Map.of();
            }
        };

        EmbeddingService embedding = new FakeEmbeddingService(64);
        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        IndexingService indexingService = new IndexingService(source, new Chunker(3000), embedding, vectorStore, 16);
        indexingService.indexProject(projectId, commitSha);
        // Lập chỉ mục thêm ở scope khác để kiểm tra lọc project_id và commit_sha
        indexingService.indexProject(otherProjectId, otherCommitSha);

        NodeSearchService nodeSearchService = new NodeSearchService(source);
        SearchFacade facade = new SearchFacade(
                embedding, vectorStore, source, nodeSearchService,
                true, 1, 0.8, 2
        );

        List<DocHit> hits = facade.searchDocs(projectId, commitSha, "đăng nhập người dùng", 1);
        // k=1, maxExtra=2 => tối đa 3 kết quả, không trùng chunk
        assertTrue(hits.size() <= 3);
        assertEquals(hits.stream().map(DocHit::chunkId).distinct().count(), hits.size());

        List<String> docIds = hits.stream().map(DocHit::docId).toList();
        assertTrue(docIds.contains("doc-login"));
        assertTrue(docIds.contains("doc-jwt") || docIds.contains("doc-ctrl"));
        assertFalse(docIds.contains("doc-unresolved"));
        assertFalse(docIds.contains("doc-other"));

        List<DocHit> expandedHits = hits.stream().filter(DocHit::expanded).toList();
        assertFalse(expandedHits.isEmpty());
        for (DocHit expanded : expandedHits) {
            assertTrue(expanded.score() <= hits.get(0).score() * 0.8 + 1e-9);
        }

        String context = facade.formatContext(hits, 5000);
        assertTrue(context.contains("(liên quan qua lời gọi hàm)"));
    }

    @Test
    void evaluateBaselineVsExpandCallsOnMockDataset() throws Exception {
        Path root = Path.of("").toAbsolutePath().getParent();
        Path mockJson = root.resolve("mock-2.1/result_1.json");
        Path questionsFile = root.resolve("eval/questions.json");
        if (!Files.exists(mockJson) || !Files.exists(questionsFile)) {
            return;
        }

        ObjectMapper mapper = new ObjectMapper();
        JsonFileDocumentSource source = new JsonFileDocumentSource(mapper, mockJson.toString());
        Long projectId = 1L;
        String commitSha = source.resolveLatestCommitSha(projectId).orElse("58629bb3d8713716511c1c59263c3f8c86816474");

        EmbeddingService embedding = new FakeEmbeddingService(128);
        InMemoryVectorStore vectorStore = new InMemoryVectorStore();
        IndexingService indexingService = new IndexingService(source, new Chunker(3000), embedding, vectorStore, 32);
        IndexingService.IndexStats stats = indexingService.indexProject(projectId, commitSha);

        List<DocumentDto> allDocs = source.loadDocuments(projectId, commitSha);
        List<CodeMapNode> allNodes = source.loadNodes(projectId, commitSha);
        List<Chunk> allChunks = vectorStore.findAllChunks(projectId, commitSha);

        var tree = mapper.readTree(questionsFile.toFile());
        var arrayNode = tree.isArray() ? tree : tree.get("questions");
        List<SearchEvaluator.EvalQuestion> questions = new ArrayList<>();
        for (var node : arrayNode) {
            questions.add(mapper.treeToValue(node, SearchEvaluator.EvalQuestion.class));
        }

        NodeSearchService nodeSearchService = new NodeSearchService(source);
        SearchFacade baselineFacade = new SearchFacade(embedding, vectorStore, source, nodeSearchService, false, 3, 0.8, 3);
        SearchFacade expandFacade = new SearchFacade(embedding, vectorStore, source, nodeSearchService, true, 3, 0.8, 3);

        SearchEvaluator evaluator = new SearchEvaluator();
        SearchEvaluator.SearchEvalReport baseReport = evaluator.evaluate(
                new SearchEvaluator.RunMetadata("now", "sample", "fake (bge-m3)", "InMemory", "json",
                        projectId, commitSha, stats.indexedDocuments(), stats.totalChunks(), 3000, 5),
                questions,
                (q, k) -> baselineFacade.searchDocs(projectId, commitSha, q, k),
                allDocs, allNodes, allChunks, null
        );
        SearchEvaluator.SearchEvalReport expReport = evaluator.evaluate(
                new SearchEvaluator.RunMetadata("now", "sample", "fake (bge-m3)", "InMemory", "json",
                        projectId, commitSha, stats.indexedDocuments(), stats.totalChunks(), 3000, 5),
                questions,
                (q, k) -> expandFacade.searchDocs(projectId, commitSha, q, k),
                allDocs, allNodes, allChunks, null
        );

        System.out.println("=== SEARCH TUNING COMPARISON (docs=" + stats.indexedDocuments() + ", chunks=" + stats.totalChunks() + ") ===");
        System.out.printf("BASELINE: overall hit@1=%.4f (%d/%d), hit@3=%.4f (%d/%d), hit@5=%.4f (%d/%d), mrr=%.4f, full_cov@5=%.4f (%s)%n",
                baseReport.overallMetrics().hitAt1(), baseReport.overallMetrics().hitsAt1(), baseReport.overallMetrics().count(),
                baseReport.overallMetrics().hitAt3(), baseReport.overallMetrics().hitsAt3(), baseReport.overallMetrics().count(),
                baseReport.overallMetrics().hitAt5(), baseReport.overallMetrics().hitsAt5(), baseReport.overallMetrics().count(),
                baseReport.overallMetrics().mrr(),
                baseReport.overallMetrics().fullCoverageAt5(), baseReport.overallMetrics().fullCoverageCount());
        var bSingle = baseReport.metricsByType().get("single_file");
        var bMulti = baseReport.metricsByType().get("multi_file");
        System.out.printf("BASELINE single_file: hit@1=%.4f (%d/%d), hit@3=%.4f (%d/%d), hit@5=%.4f (%d/%d), mrr=%.4f%n",
                bSingle.hitAt1(), bSingle.hitsAt1(), bSingle.count(), bSingle.hitAt3(), bSingle.hitsAt3(), bSingle.count(),
                bSingle.hitAt5(), bSingle.hitsAt5(), bSingle.count(), bSingle.mrr());
        System.out.printf("BASELINE multi_file: hit@1=%.4f (%d/%d), hit@3=%.4f (%d/%d), hit@5=%.4f (%d/%d), mrr=%.4f, full_cov@5=%.4f (%d)%n",
                bMulti.hitAt1(), bMulti.hitsAt1(), bMulti.count(), bMulti.hitAt3(), bMulti.hitsAt3(), bMulti.count(),
                bMulti.hitAt5(), bMulti.hitsAt5(), bMulti.count(), bMulti.mrr(), bMulti.fullCoverageAt5(), bMulti.fullCoverageCount());

        System.out.printf("EXPAND_CALLS: overall hit@1=%.4f (%d/%d), hit@3=%.4f (%d/%d), hit@5=%.4f (%d/%d), mrr=%.4f, full_cov@5=%.4f (%s)%n",
                expReport.overallMetrics().hitAt1(), expReport.overallMetrics().hitsAt1(), expReport.overallMetrics().count(),
                expReport.overallMetrics().hitAt3(), expReport.overallMetrics().hitsAt3(), expReport.overallMetrics().count(),
                expReport.overallMetrics().hitAt5(), expReport.overallMetrics().hitsAt5(), expReport.overallMetrics().count(),
                expReport.overallMetrics().mrr(),
                expReport.overallMetrics().fullCoverageAt5(), expReport.overallMetrics().fullCoverageCount());
        var eSingle = expReport.metricsByType().get("single_file");
        var eMulti = expReport.metricsByType().get("multi_file");
        System.out.printf("EXPAND_CALLS single_file: hit@1=%.4f (%d/%d), hit@3=%.4f (%d/%d), hit@5=%.4f (%d/%d), mrr=%.4f%n",
                eSingle.hitAt1(), eSingle.hitsAt1(), eSingle.count(), eSingle.hitAt3(), eSingle.hitsAt3(), eSingle.count(),
                eSingle.hitAt5(), eSingle.hitsAt5(), eSingle.count(), eSingle.mrr());
        System.out.printf("EXPAND_CALLS multi_file: hit@1=%.4f (%d/%d), hit@3=%.4f (%d/%d), hit@5=%.4f (%d/%d), mrr=%.4f, full_cov@5=%.4f (%d)%n",
                eMulti.hitAt1(), eMulti.hitsAt1(), eMulti.count(), eMulti.hitAt3(), eMulti.hitsAt3(), eMulti.count(),
                eMulti.hitAt5(), eMulti.hitsAt5(), eMulti.count(), eMulti.mrr(), eMulti.fullCoverageAt5(), eMulti.fullCoverageCount());

        Map<String, Boolean> baseHit5 = new LinkedHashMap<>();
        for (var q : questions) {
            if (!q.isTrap()) {
                baseHit5.put(q.id(), SearchEvaluator.isHitAtK(q, baselineFacade.searchDocs(projectId, commitSha, q.question(), 5), 5));
            }
        }
        for (var q : questions) {
            if (!q.isTrap()) {
                boolean h5 = SearchEvaluator.isHitAtK(q, expandFacade.searchDocs(projectId, commitSha, q.question(), 5), 5);
                if (h5 != baseHit5.get(q.id())) {
                    System.out.println("STATUS_CHANGE: " + q.id() + " (" + q.type() + ") " + baseHit5.get(q.id()) + " -> " + h5 + " | " + q.question());
                }
            }
        }
        assertNotNull(baseReport);
        assertNotNull(expReport);
    }
}
