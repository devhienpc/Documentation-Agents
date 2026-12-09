package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Kiểm thử bộ tính chỉ số {@link SearchEvaluator}: {@code hit@1}, {@code hit@3}, {@code hit@5},
 * {@code full_coverage@5}, {@code MRR}, ngưỡng câu bẫy và gợi ý nguyên nhân câu trượt bằng dữ liệu giả biết trước đáp án.
 */
class SearchEvaluatorTest {

    private DocHit hit(String chunkId, String docId, String title, String specKey, String text, double score, List<NodeRef> nodes) {
        return new DocHit(chunkId, docId, title, docId + ".md", specKey, text, score, nodes);
    }

    @Test
    void computesHitAtKFullCoverageAt5AndMrrAccuratelyOnKnownAnswers() {
        NodeRef nodeA = new NodeRef("fn_a", "loginHandler", "auth.js", 1, 10, true);
        NodeRef nodeB = new NodeRef("fn_b", "getProfile", "user.js", 5, 20, true);
        NodeRef nodeOther = new NodeRef("fn_x", "renderBoard", "board.js", 1, 15, true);

        // q1 (single_file): đúng ngay ở hạng 1 -> hit@1=1, hit@3=1, hit@5=1, RR=1.0
        SearchEvaluator.EvalQuestion q1 = new SearchEvaluator.EvalQuestion(
                "q1", "single_file", "MẪU", "Endpoint login là gì?",
                List.of("doc-a"), null, List.of(), List.of("endpoint")
        );
        // q2 (single_file): đúng ở hạng 3 -> hit@1=0, hit@3=1, hit@5=1, RR=1/3
        SearchEvaluator.EvalQuestion q2 = new SearchEvaluator.EvalQuestion(
                "q2", "single_file", "MẪU", "Token hết hạn bao lâu?",
                List.of("doc-a"), null, List.of(), List.of("ttl")
        );
        // q3 (multi_file): cần cả doc-a và doc-b; hạng 2 là doc-a, hạng 4 là doc-b -> hit@1=0, hit@3=1, hit@5=1, RR=1/2, full_coverage@5=true
        SearchEvaluator.EvalQuestion q3 = new SearchEvaluator.EvalQuestion(
                "q3", "multi_file", "MẪU", "Luồng từ login tới profile?",
                List.of("doc-a", "doc-b"), null, List.of(), List.of()
        );
        // q4 (multi_file): cần doc-a và doc-missing, nhưng top 5 chỉ có doc-a với sai spec_key -> trượt hit@5, RR=0.0, full_coverage@5=false, gợi ý DOC_NOT_INDEXED + MULTI_DOC_PARTIAL
        SearchEvaluator.EvalQuestion q4 = new SearchEvaluator.EvalQuestion(
                "q4", "multi_file", "MẪU", "Hàm verifyJwtToken xử lý với doc-missing thế nào?",
                List.of("doc-a", "doc-missing"), null, List.of(), List.of("security_policy")
        );
        // q5 (trap): câu bẫy, không tính vào hit@k hay MRR
        SearchEvaluator.EvalQuestion q5 = new SearchEvaluator.EvalQuestion(
                "q5", "trap", "CÂU BẪY", "Tích hợp thanh toán Stripe ở đâu?",
                List.of(), null, List.of(), List.of()
        );

        Map<String, List<DocHit>> cannedResults = Map.of(
                q1.question(), List.of(
                        hit("doc-a#0#0", "doc-a", "Auth", "Endpoint", "Endpoint: POST /login", 0.91, List.of(nodeA))
                ),
                q2.question(), List.of(
                        hit("doc-x#0#0", "doc-x", "Other", "overview", "unrelated", 0.88, List.of(nodeOther)),
                        hit("doc-a#0#0", "doc-a", "Auth", "endpoint", "wrong spec key", 0.84, List.of(nodeA)),
                        hit("doc-a#1#0", "doc-a", "Auth", "token_ttl", "TTL: 3600s", 0.80, List.of(nodeA))
                ),
                q3.question(), List.of(
                        hit("doc-x#0#0", "doc-x", "Other", "overview", "unrelated", 0.86, List.of(nodeOther)),
                        hit("doc-a#0#0", "doc-a", "Auth", "endpoint", "POST /login", 0.83, List.of(nodeA)),
                        hit("doc-x#1#0", "doc-x", "Other", "notes", "unrelated 2", 0.79, List.of(nodeOther)),
                        hit("doc-b#0#0", "doc-b", "Profile", "endpoint", "GET /me", 0.76, List.of(nodeB))
                ),
                q4.question(), List.of(
                        hit("doc-a#0#0", "doc-a", "Auth", "endpoint", "This English chunk describes the login endpoint flow without mentioning that helper identifier.", 0.75, List.of(nodeA))
                ),
                q5.question(), List.of(
                        hit("doc-x#0#0", "doc-x", "Tài liệu Board", "overview", "unrelated", 0.25, List.of(nodeOther))
                )
        );

        List<DocumentDto> docs = List.of(
                new DocumentDto("doc-a", "Auth", "auth.md", "", "", List.of("fn_a"),
                        List.of(new SpecItem("endpoint", "POST /login"))),
                new DocumentDto("doc-b", "Profile", "user.md", "", "", List.of("fn_b"),
                        List.of(new SpecItem("endpoint", "GET /me")))
        );
        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("fn_a", "loginHandler", "auth.js", 1, 10, List.of()),
                new CodeMapNode("fn_jwt", "verifyJwtToken", "jwt.js", 1, 20, List.of()),
                new CodeMapNode("fn_b", "getProfile", "user.js", 5, 20, List.of())
        );
        List<Chunk> indexedChunks = List.of(
                new Chunk("doc-a#0#0", 1L, "sha", "doc-a", "Auth", "auth.md", "endpoint", 0, 0, List.of("fn_a"),
                        "This English chunk describes the login endpoint flow without mentioning that helper identifier.", null),
                new Chunk("doc-b#0#0", 1L, "sha", "doc-b", "Profile", "user.md", "endpoint", 0, 0, List.of("fn_b"),
                        "GET /me returns user profile", null)
        );

        SearchEvaluator.RunMetadata meta = new SearchEvaluator.RunMetadata(
                "2026-12-09 12:00:00", "CÂU MẪU", "fake (bge-m3)", "InMemoryVectorStore",
                "json", 1L, "sha", 2, 2, 3000, 5
        );

        SearchEvaluator evaluator = new SearchEvaluator();
        SearchEvaluator.SearchEvalReport report = evaluator.evaluate(
                meta,
                List.of(q1, q2, q3, q4, q5),
                (query, k) -> cannedResults.getOrDefault(query, List.of()),
                docs,
                nodes,
                indexedChunks,
                null
        );

        // 4 câu tính điểm (q1, q2, q3, q4); q5 là câu bẫy
        SearchEvaluator.MetricGroup overall = report.overallMetrics();
        assertEquals(4, overall.count());
        assertEquals(1, overall.hitsAt1());
        assertEquals(0.25, overall.hitAt1(), 1e-6);
        assertEquals(3, overall.hitsAt3());
        assertEquals(0.75, overall.hitAt3(), 1e-6);
        assertEquals(3, overall.hitsAt5());
        assertEquals(0.75, overall.hitAt5(), 1e-6);

        // MRR = (1.0 + 1/3 + 1/2 + 0.0) / 4 = (11/6) / 4 = 11/24
        double expectedMrr = (1.0 + (1.0 / 3.0) + 0.5 + 0.0) / 4.0;
        assertEquals(expectedMrr, overall.mrr(), 1e-6);

        // full_coverage@5 cho 2 câu multi_file (q3 đạt, q4 trượt -> 1/2 = 0.5)
        SearchEvaluator.MetricGroup multiStats = report.metricsByType().get("multi_file");
        assertNotNull(multiStats);
        assertEquals(2, multiStats.count());
        assertEquals(1, multiStats.fullCoverageCount());
        assertEquals(0.5, multiStats.fullCoverageAt5(), 1e-6);

        // Câu bẫy q5 được ghi nhận riêng, có top_score = 0.25 < min(normal) = 0.75 -> tách hoàn toàn
        assertEquals(1, report.trapResults().size());
        assertEquals("Tài liệu Board", report.trapResults().get(0).topDocTitle());
        assertTrue(report.thresholdSuggestion().completelySeparated());

        // Câu trượt q4 có gợi ý DOC_NOT_INDEXED, IDENTIFIER_IN_QUERY, MULTI_DOC_PARTIAL, LANGUAGE_MISMATCH
        assertEquals(1, report.missedQuestions().size());
        List<String> q4Reasons = report.missedQuestions().get(0).suggestedReasons();
        assertTrue(q4Reasons.contains(SearchEvaluator.REASON_DOC_NOT_INDEXED));
        assertTrue(q4Reasons.contains(SearchEvaluator.REASON_IDENTIFIER_IN_QUERY));
        assertTrue(q4Reasons.contains(SearchEvaluator.REASON_MULTI_DOC_PARTIAL));
        assertTrue(q4Reasons.contains(SearchEvaluator.REASON_LANGUAGE_MISMATCH));

        String markdown = evaluator.renderMarkdown(report);
        assertTrue(markdown.contains("Full Coverage@5"));
        assertTrue(markdown.contains("DOC_NOT_INDEXED"));
        assertTrue(markdown.contains("## 6. Đề xuất"));
    }
}
