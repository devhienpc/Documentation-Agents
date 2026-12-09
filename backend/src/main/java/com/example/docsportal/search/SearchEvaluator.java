package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Bộ tính chỉ số đánh giá tìm kiếm ({@code hit@1}, {@code hit@3}, {@code hit@5}, {@code full_coverage@5}, {@code MRR}),
 * phân tích phân bố điểm câu bẫy, so sánh với lần đo trước và gợi ý nguyên nhân câu trượt tự động.
 */
public class SearchEvaluator {

    public static final String REASON_DOC_NOT_INDEXED = "DOC_NOT_INDEXED";
    public static final String REASON_IDENTIFIER_IN_QUERY = "IDENTIFIER_IN_QUERY";
    public static final String REASON_CHUNK_TOO_LONG = "CHUNK_TOO_LONG";
    public static final String REASON_MULTI_DOC_PARTIAL = "MULTI_DOC_PARTIAL";
    public static final String REASON_LANGUAGE_MISMATCH = "LANGUAGE_MISMATCH";
    public static final String REASON_LABEL_SUSPECT = "LABEL_SUSPECT";

    public static final List<String> ALL_REASON_GROUPS = List.of(
            REASON_DOC_NOT_INDEXED,
            REASON_IDENTIFIER_IN_QUERY,
            REASON_CHUNK_TOO_LONG,
            REASON_MULTI_DOC_PARTIAL,
            REASON_LANGUAGE_MISMATCH,
            REASON_LABEL_SUSPECT
    );

    private static final Pattern TOKEN_SPLIT = Pattern.compile("[^\\p{L}\\p{N}._-]+");
    private static final Pattern CAMEL_CASE_PATTERN = Pattern.compile(".*[a-z][A-Z].*");
    private static final String VIETNAMESE_DIACRITICS =
            "àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđ"
            + "ÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EvalQuestion(
            @JsonProperty("id") String id,
            @JsonProperty("type") String type,
            @JsonProperty("note") String note,
            @JsonProperty("question") String question,
            @JsonProperty("expected_doc_ids") List<String> expectedDocIds,
            @JsonProperty("expected_doc_id") String legacyExpectedDocId,
            @JsonProperty("expected_node_ids") List<String> expectedNodeIds,
            @JsonProperty("expected_spec_key_contains") List<String> expectedSpecKeyContains
    ) {
        public List<String> effectiveExpectedDocIds() {
            if (expectedDocIds != null && !expectedDocIds.isEmpty()) {
                return expectedDocIds.stream().filter(s -> s != null && !s.isBlank()).toList();
            }
            if (legacyExpectedDocId != null && !legacyExpectedDocId.isBlank()) {
                return List.of(legacyExpectedDocId.trim());
            }
            return List.of();
        }

        public boolean isTrap() {
            return "trap".equalsIgnoreCase(type) || effectiveExpectedDocIds().isEmpty();
        }

        public boolean isSampleQuestion() {
            return note != null && (note.toUpperCase(Locale.ROOT).contains("MẪU")
                    || note.toUpperCase(Locale.ROOT).contains("CÂU BẪY"));
        }
    }

    public record MetricGroup(
            int count,
            int hitsAt1,
            double hitAt1,
            int hitsAt3,
            double hitAt3,
            int hitsAt5,
            double hitAt5,
            double mrr,
            Integer fullCoverageCount,
            Double fullCoverageAt5
    ) {
    }

    public record ScoreSummary(
            int count,
            double min,
            double median,
            double max
    ) {
    }

    public record ThresholdSuggestion(
            boolean separable,
            boolean completelySeparated,
            Double suggestedThreshold,
            int correctClassified,
            int totalQuestions,
            String note
    ) {
    }

    public record TrapResult(
            String id,
            String question,
            double topScore,
            String topDocId,
            String topDocTitle
    ) {
    }

    public record ReturnedChunkSummary(
            int rank,
            String chunkId,
            String docId,
            String specKey,
            double score,
            String textPreview150
    ) {
    }

    public record MissedQuestionAnalysis(
            String id,
            String type,
            String question,
            List<String> expectedDocIds,
            List<String> expectedSpecKeyContains,
            List<ReturnedChunkSummary> top5,
            List<String> suggestedReasons,
            String humanVerifiedReason
    ) {
    }

    public record PreviousEvalSummary(
            String fileName,
            int documentCount,
            Integer chunkCount,
            String embeddingInfo,
            Double hitAt1,
            Double hitAt3,
            Double hitAt5,
            Double mrr,
            Double multiFileFullCoverageAt5
    ) {
    }

    public record RunMetadata(
            String runTimestamp,
            String questionSourceLabel,
            String embeddingModel,
            String vectorDbName,
            String searchSource,
            Long projectId,
            String commitSha,
            int documentCount,
            int chunkCount,
            int maxChars,
            int topK
    ) {
    }

    public record SearchEvalReport(
            RunMetadata metadata,
            MetricGroup overallMetrics,
            Map<String, MetricGroup> metricsByType,
            List<TrapResult> trapResults,
            ScoreSummary normalScoreDistribution,
            ScoreSummary trapScoreDistribution,
            ThresholdSuggestion thresholdSuggestion,
            PreviousEvalSummary previousRun,
            List<MissedQuestionAnalysis> missedQuestions,
            Map<String, Integer> missedByReasonGroup,
            List<String> recommendations
    ) {
    }

    /**
     * Hàm tìm kiếm trừu tượng để dễ kiểm thử {@link SearchEvaluator} độc lập không cần mạng hay Qdrant.
     */
    @FunctionalInterface
    public interface DocSearcher {
        List<DocHit> search(String query, int k);
    }

    /**
     * Đánh giá toàn bộ danh sách câu hỏi và tạo {@link SearchEvalReport} hoàn chỉnh.
     */
    public SearchEvalReport evaluate(
            RunMetadata metadata,
            List<EvalQuestion> questions,
            DocSearcher searcher,
            List<DocumentDto> allDocuments,
            List<CodeMapNode> allNodes,
            List<Chunk> allIndexedChunks,
            PreviousEvalSummary previousRun
    ) {
        int topK = metadata.topK() > 0 ? metadata.topK() : 5;

        Map<String, List<Chunk>> indexedChunksByDoc = new LinkedHashMap<>();
        List<Integer> chunkLengths = new ArrayList<>();
        for (Chunk c : allIndexedChunks) {
            indexedChunksByDoc.computeIfAbsent(c.docId(), k -> new ArrayList<>()).add(c);
            chunkLengths.add(c.text() != null ? c.text().length() : 0);
        }
        int p90ChunkLength = percentile90(chunkLengths);

        Map<String, DocumentDto> docMap = allDocuments.stream()
                .filter(d -> d != null && d.docId() != null)
                .collect(Collectors.toMap(DocumentDto::docId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        Set<String> codeMapNamesLower = allNodes.stream()
                .filter(n -> n != null && n.name() != null && !n.name().isBlank())
                .flatMap(n -> extractMatchableNodeNames(n.name()).stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));

        List<Double> normalTopScores = new ArrayList<>();
        List<Double> hitNormalTopScores = new ArrayList<>();
        List<Double> trapTopScores = new ArrayList<>();
        List<TrapResult> trapResults = new ArrayList<>();

        // Lưu kết quả từng câu thường để tính chỉ số và phân tích câu trượt
        record ScoredOutcome(
                EvalQuestion question,
                List<DocHit> hits,
                boolean hit1,
                boolean hit3,
                boolean hit5,
                double rr,
                boolean fullCov5
        ) {
        }
        List<ScoredOutcome> outcomes = new ArrayList<>();

        for (EvalQuestion q : questions) {
            List<DocHit> hits = searcher.search(q.question(), topK);
            double topScore = hits.isEmpty() ? 0.0 : hits.get(0).score();

            if (q.isTrap()) {
                trapTopScores.add(topScore);
                String topDocId = hits.isEmpty() ? "none" : hits.get(0).docId();
                String topDocTitle = hits.isEmpty() ? "(không có)" : hits.get(0).docTitle();
                trapResults.add(new TrapResult(q.id(), q.question(), topScore, topDocId, topDocTitle));
                continue;
            }

            normalTopScores.add(topScore);
            boolean h1 = isHitAtK(q, hits, 1);
            boolean h3 = isHitAtK(q, hits, 3);
            boolean h5 = isHitAtK(q, hits, 5);
            double rr = reciprocalRank(q, hits, 5);
            boolean fullCov5 = isFullCoverageAtK(q, hits, 5);
            if (h5) {
                hitNormalTopScores.add(topScore);
            }
            outcomes.add(new ScoredOutcome(q, hits, h1, h3, h5, rr, fullCov5));
        }

        // Tính chỉ số tổng và theo từng loại câu
        MetricGroup overall = computeMetricGroup(
                outcomes.stream().map(o -> new boolean[]{o.hit1(), o.hit3(), o.hit5(), o.fullCov5()}).toList(),
                outcomes.stream().map(ScoredOutcome::rr).toList(),
                outcomes.stream().anyMatch(o -> "multi_file".equalsIgnoreCase(o.question().type()))
                        ? filterMultiFileCoverage(outcomes.stream().filter(o -> "multi_file".equalsIgnoreCase(o.question().type())).map(ScoredOutcome::fullCov5).toList())
                        : null
        );

        Map<String, List<ScoredOutcome>> byTypeRaw = outcomes.stream()
                .collect(Collectors.groupingBy(o -> o.question().type() != null ? o.question().type() : "other",
                        LinkedHashMap::new, Collectors.toList()));

        Map<String, MetricGroup> metricsByType = new LinkedHashMap<>();
        for (Map.Entry<String, List<ScoredOutcome>> entry : byTypeRaw.entrySet()) {
            String type = entry.getKey();
            List<ScoredOutcome> group = entry.getValue();
            boolean isMulti = "multi_file".equalsIgnoreCase(type);
            MetricGroup mg = computeMetricGroup(
                    group.stream().map(o -> new boolean[]{o.hit1(), o.hit3(), o.hit5(), o.fullCov5()}).toList(),
                    group.stream().map(ScoredOutcome::rr).toList(),
                    isMulti ? filterMultiFileCoverage(group.stream().map(ScoredOutcome::fullCov5).toList()) : null
            );
            metricsByType.put(type, mg);
        }

        ScoreSummary normalDist = summarizeScores(normalTopScores);
        ScoreSummary trapDist = summarizeScores(trapTopScores);
        ThresholdSuggestion thresholdSuggestion = suggestThreshold(normalTopScores, trapTopScores);

        double highScoreForSuspect = !hitNormalTopScores.isEmpty()
                ? Math.max(0.50, summarizeScores(hitNormalTopScores).median())
                : 0.60;

        // Phân tích câu trượt hit@5
        Map<String, Integer> reasonCounts = new LinkedHashMap<>();
        for (String r : ALL_REASON_GROUPS) {
            reasonCounts.put(r, 0);
        }

        List<MissedQuestionAnalysis> missedQuestions = new ArrayList<>();
        for (ScoredOutcome o : outcomes) {
            if (o.hit5()) {
                continue;
            }
            EvalQuestion q = o.question();
            List<DocHit> top5 = o.hits().subList(0, Math.min(5, o.hits().size()));
            List<String> reasons = classifyFailureReasons(
                    q,
                    top5,
                    indexedChunksByDoc,
                    docMap,
                    codeMapNamesLower,
                    metadata.maxChars(),
                    p90ChunkLength,
                    highScoreForSuspect
            );
            for (String reason : reasons) {
                if (reasonCounts.containsKey(reason)) {
                    reasonCounts.put(reason, reasonCounts.get(reason) + 1);
                }
            }

            List<ReturnedChunkSummary> top5Summaries = new ArrayList<>(top5.size());
            for (int i = 0; i < top5.size(); i++) {
                DocHit h = top5.get(i);
                top5Summaries.add(new ReturnedChunkSummary(
                        i + 1,
                        h.chunkId(),
                        h.docId(),
                        h.specKey(),
                        h.score(),
                        preview150(h.text())
                ));
            }

            missedQuestions.add(new MissedQuestionAnalysis(
                    q.id(),
                    q.type(),
                    q.question(),
                    q.effectiveExpectedDocIds(),
                    q.expectedSpecKeyContains() != null ? q.expectedSpecKeyContains() : List.of(),
                    top5Summaries,
                    reasons,
                    ""
            ));
        }

        List<String> recommendations = buildRecommendations(
                metadata,
                overall,
                missedQuestions.size(),
                reasonCounts,
                thresholdSuggestion
        );

        return new SearchEvalReport(
                metadata,
                overall,
                metricsByType,
                trapResults,
                normalDist,
                trapDist,
                thresholdSuggestion,
                previousRun,
                missedQuestions,
                reasonCounts,
                recommendations
        );
    }

    public static boolean isMatchingHit(EvalQuestion q, DocHit hit) {
        List<String> expectedDocs = q.effectiveExpectedDocIds();
        if (expectedDocs.isEmpty() || hit == null || !expectedDocs.contains(hit.docId())) {
            return false;
        }
        List<String> expectedSpecSubs = q.expectedSpecKeyContains();
        if (expectedSpecSubs == null || expectedSpecSubs.isEmpty()) {
            return true;
        }
        String actualKey = hit.specKey() != null ? hit.specKey().toLowerCase(Locale.ROOT) : "";
        for (String sub : expectedSpecSubs) {
            if (sub != null && !sub.isBlank() && actualKey.contains(sub.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    public static boolean isHitAtK(EvalQuestion q, List<DocHit> hits, int k) {
        int limit = Math.min(Math.max(0, k), hits.size());
        for (int i = 0; i < limit; i++) {
            if (isMatchingHit(q, hits.get(i))) {
                return true;
            }
        }
        return false;
    }

    public static double reciprocalRank(EvalQuestion q, List<DocHit> hits, int maxK) {
        int limit = Math.min(Math.max(0, maxK), hits.size());
        for (int i = 0; i < limit; i++) {
            if (isMatchingHit(q, hits.get(i))) {
                return 1.0 / (i + 1);
            }
        }
        return 0.0;
    }

    public static boolean isFullCoverageAtK(EvalQuestion q, List<DocHit> hits, int k) {
        List<String> expectedDocs = q.effectiveExpectedDocIds();
        if (expectedDocs.isEmpty()) {
            return false;
        }
        int limit = Math.min(Math.max(0, k), hits.size());
        Set<String> foundDocs = new LinkedHashSet<>();
        for (int i = 0; i < limit; i++) {
            foundDocs.add(hits.get(i).docId());
        }
        return foundDocs.containsAll(expectedDocs);
    }

    private List<String> classifyFailureReasons(
            EvalQuestion q,
            List<DocHit> top5,
            Map<String, List<Chunk>> indexedChunksByDoc,
            Map<String, DocumentDto> docMap,
            Set<String> codeMapNamesLower,
            int maxChars,
            int p90ChunkLength,
            double highScoreForSuspect
    ) {
        List<String> reasons = new ArrayList<>();
        List<String> expectedDocs = q.effectiveExpectedDocIds();

        // 1. DOC_NOT_INDEXED
        boolean anyMissingInIndex = false;
        List<Chunk> expectedDocChunks = new ArrayList<>();
        for (String docId : expectedDocs) {
            List<Chunk> docChunks = indexedChunksByDoc.getOrDefault(docId, List.of());
            if (docChunks.isEmpty()) {
                anyMissingInIndex = true;
            } else {
                expectedDocChunks.addAll(docChunks);
            }
        }
        if (anyMissingInIndex) {
            reasons.add(REASON_DOC_NOT_INDEXED);
        }

        // Lọc chunk mong đợi khớp cả specKey (nếu có), nếu không có thì xét toàn bộ chunk của tài liệu mong đợi
        List<Chunk> targetChunks = filterTargetChunks(q, expectedDocChunks);

        // 2. IDENTIFIER_IN_QUERY
        if (!targetChunks.isEmpty() && hasIdentifierMatchedInCodeMapButMissingInChunks(q.question(), codeMapNamesLower, targetChunks)) {
            reasons.add(REASON_IDENTIFIER_IN_QUERY);
        }

        // 3. CHUNK_TOO_LONG
        if (!targetChunks.isEmpty()) {
            boolean tooLong = targetChunks.stream().anyMatch(c -> {
                int len = c.text() != null ? c.text().length() : 0;
                boolean split = c.part() > 0;
                boolean overConfig = maxChars > 0 && len > maxChars;
                boolean inTopLongest = p90ChunkLength > 0 && len >= p90ChunkLength && len >= (int) (maxChars * 0.7);
                return overConfig || split || inTopLongest;
            });
            if (tooLong) {
                reasons.add(REASON_CHUNK_TOO_LONG);
            }
        }

        // 4. MULTI_DOC_PARTIAL
        if ("multi_file".equalsIgnoreCase(q.type()) || expectedDocs.size() > 1) {
            Set<String> top5DocIds = top5.stream().map(DocHit::docId).collect(Collectors.toSet());
            long matchedDocCount = expectedDocs.stream().filter(top5DocIds::contains).count();
            if (matchedDocCount > 0) {
                reasons.add(REASON_MULTI_DOC_PARTIAL);
            }
        }

        // 5. LANGUAGE_MISMATCH
        if (!targetChunks.isEmpty() && isLanguageMismatch(q.question(), targetChunks)) {
            reasons.add(REASON_LANGUAGE_MISMATCH);
        }

        // 6. LABEL_SUSPECT
        if (!expectedDocChunks.isEmpty() && !top5.isEmpty() && top5.get(0).score() >= highScoreForSuspect) {
            Set<String> expectedSourceNodes = new LinkedHashSet<>();
            for (String docId : expectedDocs) {
                DocumentDto dto = docMap.get(docId);
                if (dto != null && dto.sourceNodeIds() != null) {
                    expectedSourceNodes.addAll(dto.sourceNodeIds());
                }
                for (Chunk c : indexedChunksByDoc.getOrDefault(docId, List.of())) {
                    expectedSourceNodes.addAll(c.sourceNodeIds());
                }
            }
            Set<String> top5Nodes = top5.stream()
                    .flatMap(h -> h.sourceNodes().stream())
                    .map(NodeRef::nodeId)
                    .collect(Collectors.toSet());
            if (Collections.disjoint(expectedSourceNodes, top5Nodes)) {
                reasons.add(REASON_LABEL_SUSPECT);
            }
        }

        return reasons;
    }

    private List<Chunk> filterTargetChunks(EvalQuestion q, List<Chunk> expectedDocChunks) {
        if (expectedDocChunks.isEmpty()) {
            return List.of();
        }
        List<String> subs = q.expectedSpecKeyContains();
        if (subs == null || subs.isEmpty()) {
            return expectedDocChunks;
        }
        List<Chunk> matched = expectedDocChunks.stream()
                .filter(c -> {
                    String key = c.specKey() != null ? c.specKey().toLowerCase(Locale.ROOT) : "";
                    return subs.stream().anyMatch(s -> s != null && !s.isBlank() && key.contains(s.toLowerCase(Locale.ROOT)));
                })
                .toList();
        return matched.isEmpty() ? expectedDocChunks : matched;
    }

    private boolean hasIdentifierMatchedInCodeMapButMissingInChunks(
            String question,
            Set<String> codeMapNamesLower,
            List<Chunk> targetChunks
    ) {
        if (question == null || question.isBlank() || codeMapNamesLower.isEmpty()) {
            return false;
        }
        String combinedChunkTextLower = targetChunks.stream()
                .map(c -> c.text() != null ? c.text().toLowerCase(Locale.ROOT) : "")
                .collect(Collectors.joining("\n"));

        String[] rawTokens = TOKEN_SPLIT.split(question);
        for (String raw : rawTokens) {
            String token = trimEdgePunctuation(raw);
            if (token.length() < 2 || !looksLikeIdentifier(token)) {
                continue;
            }
            String lower = token.toLowerCase(Locale.ROOT);
            boolean inCodeMap = codeMapNamesLower.contains(lower);
            if (!inCodeMap && lower.contains(".")) {
                String lastSegment = lower.substring(lower.lastIndexOf('.') + 1);
                inCodeMap = lastSegment.length() >= 2 && codeMapNamesLower.contains(lastSegment);
            }
            if (inCodeMap && !combinedChunkTextLower.contains(lower)) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeIdentifier(String token) {
        if (token.contains("_") || token.contains(".") || token.contains("-")) {
            return token.chars().anyMatch(Character::isLetter);
        }
        return CAMEL_CASE_PATTERN.matcher(token).matches();
    }

    private static List<String> extractMatchableNodeNames(String nodeName) {
        String lower = nodeName.trim().toLowerCase(Locale.ROOT);
        List<String> names = new ArrayList<>(2);
        names.add(lower);
        int dotIdx = lower.lastIndexOf('.');
        if (dotIdx >= 0 && dotIdx + 1 < lower.length()) {
            names.add(lower.substring(dotIdx + 1));
        }
        return names;
    }

    private static boolean isLanguageMismatch(String question, List<Chunk> targetChunks) {
        if (question == null || question.isBlank() || targetChunks.isEmpty()) {
            return false;
        }
        boolean queryVi = countVietnameseChars(question) >= 2;
        boolean queryEn = countVietnameseChars(question) == 0 && countAsciiWords(question) >= 3;

        String chunkText = targetChunks.stream()
                .map(c -> c.text() != null ? c.text() : "")
                .collect(Collectors.joining(" "));
        int chunkWords = Math.max(1, chunkText.trim().split("\\s+").length);
        if (chunkWords < 6) {
            return false;
        }
        long viWordsInChunk = countWordsWithVietnameseDiacritics(chunkText);
        double viWordRatio = (double) viWordsInChunk / chunkWords;

        boolean chunkMostlyEn = viWordRatio < 0.03;
        boolean chunkMostlyVi = viWordRatio >= 0.15;

        return (queryVi && chunkMostlyEn) || (queryEn && chunkMostlyVi);
    }

    private static int countVietnameseChars(String text) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (VIETNAMESE_DIACRITICS.indexOf(text.charAt(i)) >= 0) {
                count++;
            }
        }
        return count;
    }

    private static int countAsciiWords(String text) {
        Matcher m = Pattern.compile("\\b[A-Za-z]{2,}\\b").matcher(text);
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count;
    }

    private static long countWordsWithVietnameseDiacritics(String text) {
        String[] words = text.trim().split("\\s+");
        long count = 0;
        for (String w : words) {
            if (countVietnameseChars(w) > 0) {
                count++;
            }
        }
        return count;
    }

    private static String trimEdgePunctuation(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == '.' || s.charAt(start) == '-' || s.charAt(start) == '_')) {
            start++;
        }
        while (end > start && (s.charAt(end - 1) == '.' || s.charAt(end - 1) == '-' || s.charAt(end - 1) == '_')) {
            end--;
        }
        return s.substring(start, end);
    }

    public static ScoreSummary summarizeScores(List<Double> scores) {
        if (scores == null || scores.isEmpty()) {
            return new ScoreSummary(0, 0.0, 0.0, 0.0);
        }
        List<Double> sorted = new ArrayList<>(scores);
        Collections.sort(sorted);
        int n = sorted.size();
        double min = sorted.get(0);
        double max = sorted.get(n - 1);
        double median = (n % 2 == 1)
                ? sorted.get(n / 2)
                : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
        return new ScoreSummary(n, min, median, max);
    }

    public static ThresholdSuggestion suggestThreshold(List<Double> normalScores, List<Double> trapScores) {
        int total = (normalScores != null ? normalScores.size() : 0) + (trapScores != null ? trapScores.size() : 0);
        if (normalScores == null || normalScores.isEmpty() || trapScores == null || trapScores.isEmpty()) {
            return new ThresholdSuggestion(
                    false,
                    false,
                    null,
                    0,
                    total,
                    "Chưa đủ cả hai nhóm câu thường và câu bẫy để gợi ý ngưỡng tách điểm."
            );
        }

        List<Double> allSorted = new ArrayList<>(total);
        allSorted.addAll(normalScores);
        allSorted.addAll(trapScores);
        allSorted.sort(Comparator.naturalOrder());

        List<Double> candidates = new ArrayList<>();
        candidates.add(allSorted.get(0) - 0.001);
        for (int i = 0; i < allSorted.size() - 1; i++) {
            double a = allSorted.get(i);
            double b = allSorted.get(i + 1);
            if (b - a > 1e-9) {
                candidates.add((a + b) / 2.0);
            }
        }
        candidates.add(allSorted.get(allSorted.size() - 1) + 0.001);

        double bestThreshold = candidates.get(0);
        int bestCorrect = -1;
        int bestCorrectNormal = 0;
        int bestCorrectTrap = 0;
        double bestBalancedAcc = -1.0;

        for (double t : candidates) {
            int cNorm = (int) normalScores.stream().filter(s -> s >= t).count();
            int cTrap = (int) trapScores.stream().filter(s -> s < t).count();
            int cTotal = cNorm + cTrap;
            double balanced = 0.5 * ((double) cNorm / normalScores.size() + (double) cTrap / trapScores.size());
            if (cTotal > bestCorrect || (cTotal == bestCorrect && balanced > bestBalancedAcc)) {
                bestCorrect = cTotal;
                bestCorrectNormal = cNorm;
                bestCorrectTrap = cTrap;
                bestBalancedAcc = balanced;
                bestThreshold = t;
            }
        }

        double minNorm = Collections.min(normalScores);
        double maxTrap = Collections.max(trapScores);
        boolean completelySeparated = minNorm > maxTrap;
        int majorityBaseline = Math.max(normalScores.size(), trapScores.size());
        boolean separable = completelySeparated
                || (bestCorrect > majorityBaseline && bestCorrectNormal > 0 && bestCorrectTrap > 0);

        if (!separable) {
            return new ThresholdSuggestion(
                    false,
                    false,
                    null,
                    bestCorrect,
                    total,
                    "Phân bố top_score của câu thường và câu bẫy hiện chồng lấn mạnh, chưa tách được bằng một ngưỡng đơn lẻ (chỉ là quan sát trên tập dữ liệu nhỏ 25 câu, chưa phải kết luận)."
            );
        }

        String note = String.format(Locale.ROOT,
                "Ngưỡng gợi ý top_score >= %.4f phân loại đúng %d/%d câu (%s). Lưu ý: đây chỉ là gợi ý sơ bộ từ dữ liệu nhỏ, chưa phải kết luận cuối cùng.",
                bestThreshold,
                bestCorrect,
                total,
                completelySeparated ? "hai nhóm tách hoàn toàn" : "có chồng lấn một phần"
        );
        return new ThresholdSuggestion(true, completelySeparated, bestThreshold, bestCorrect, total, note);
    }

    private MetricGroup computeMetricGroup(
            List<boolean[]> flagsList,
            List<Double> rrs,
            int[] multiFileCoveragePair
    ) {
        int total = flagsList.size();
        if (total == 0) {
            return new MetricGroup(0, 0, 0.0, 0, 0.0, 0, 0.0, 0.0, null, null);
        }
        int h1 = 0;
        int h3 = 0;
        int h5 = 0;
        for (boolean[] f : flagsList) {
            if (f[0]) h1++;
            if (f[1]) h3++;
            if (f[2]) h5++;
        }
        double sumRr = rrs.stream().mapToDouble(Double::doubleValue).sum();
        Integer covCount = null;
        Double covRate = null;
        if (multiFileCoveragePair != null) {
            int multiTotal = multiFileCoveragePair[0];
            covCount = multiFileCoveragePair[1];
            covRate = multiTotal == 0 ? 0.0 : (double) covCount / multiTotal;
        }
        return new MetricGroup(
                total,
                h1, (double) h1 / total,
                h3, (double) h3 / total,
                h5, (double) h5 / total,
                sumRr / total,
                covCount,
                covRate
        );
    }

    private int[] filterMultiFileCoverage(List<Boolean> covFlags) {
        int total = covFlags.size();
        int covered = (int) covFlags.stream().filter(Boolean::booleanValue).count();
        return new int[]{total, covered};
    }

    private int percentile90(List<Integer> values) {
        if (values.size() < 10) {
            return 0;
        }
        List<Integer> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int idx = Math.min(sorted.size() - 1, (int) Math.floor(0.90 * sorted.size()));
        return sorted.get(idx);
    }

    private static String preview150(String text) {
        if (text == null) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= 150) {
            return normalized;
        }
        return normalized.substring(0, 150) + "...";
    }

    private List<String> buildRecommendations(
            RunMetadata meta,
            MetricGroup overall,
            int missedCount,
            Map<String, Integer> reasonCounts,
            ThresholdSuggestion threshold
    ) {
        List<String> recs = new ArrayList<>();
        if (meta.embeddingModel().toLowerCase(Locale.ROOT).startsWith("fake")) {
            recs.add("Hiện đang chạy với FakeEmbeddingService (băm từ vựng cục bộ, không hiểu ngữ nghĩa đồng nghĩa Việt-Anh). Cần đo lại với mô hình embedding thực tế (ví dụ bge-m3 qua Ollama hoặc text-embedding-3-small) trước khi chốt ngưỡng điểm cho tầng Chat.");
        }
        if (meta.questionSourceLabel().contains("MẪU")) {
            recs.add("Bộ câu hỏi hiện tại vẫn đang chứa các câu mẫu (tham chiếu doc-auth-01, doc-user-02). Nhóm nên biên soạn bộ 25 câu hỏi thật bám sát các module của dự án chính trong MySQL để phản ánh sát hơn chất lượng truy xuất.");
        }
        int idMisses = reasonCounts.getOrDefault(REASON_IDENTIFIER_IN_QUERY, 0);
        if (idMisses > 0) {
            recs.add("Có " + idMisses + " câu trượt thuộc nhóm IDENTIFIER_IN_QUERY (câu hỏi nêu tên hàm/định danh cụ thể trong code_map nhưng tìm kiếm vector bỏ sót). Đề xuất cân nhắc bổ sung tìm kiếm từ khóa (BM25/FULLTEXT) hoặc kết hợp tra cứu SearchFacade.findNodes ở giai đoạn tiếp theo.");
        } else {
            recs.add("Dù hiện có 0 câu trượt gắn nhãn IDENTIFIER_IN_QUERY, với các truy vấn nêu đích danh tên hàm hoặc tên file (như login, auth.js), tầng Chat vẫn nên kết hợp gọi SearchFacade.findNodes / findNodesByFile bên cạnh searchDocs.");
        }
        int notIndexed = reasonCounts.getOrDefault(REASON_DOC_NOT_INDEXED, 0);
        if (notIndexed > 0) {
            recs.add("Có " + notIndexed + " câu trượt thuộc nhóm DOC_NOT_INDEXED: cần kiểm tra lại xem expected_doc_ids trong bộ câu hỏi có khớp với doc_id thực tế trong MySQL/Qdrant hay tài liệu có specs rỗng.");
        }
        int langMiss = reasonCounts.getOrDefault(REASON_LANGUAGE_MISMATCH, 0);
        if (langMiss > 0) {
            recs.add("Có " + langMiss + " câu trượt thuộc nhóm LANGUAGE_MISMATCH (chênh lệch ngôn ngữ Việt - Anh giữa câu hỏi và nội dung spec): nên ưu tiên mô hình embedding đa ngữ như BAAI/bge-m3.");
        }
        int longMiss = reasonCounts.getOrDefault(REASON_CHUNK_TOO_LONG, 0);
        if (longMiss > 0) {
            recs.add("Có " + longMiss + " câu trượt thuộc nhóm CHUNK_TOO_LONG: cân nhắc giảm search.chunk.max-chars (hiện là " + meta.maxChars() + " ký tự) xuống khoảng 1200-1800 ký tự để tăng độ tập trung của vector.");
        }
        int suspect = reasonCounts.getOrDefault(REASON_LABEL_SUSPECT, 0);
        if (suspect > 0) {
            recs.add("Có " + suspect + " câu trượt thuộc nhóm LABEL_SUSPECT (top 1 có điểm tương đồng cao nhưng thuộc tài liệu/node khác với nhãn chuẩn): cần rà soát thủ công lại expected_doc_ids của các câu này.");
        }
        if (missedCount == 0 && overall.count() > 0) {
            recs.add("Toàn bộ câu tính điểm đều đạt hit@5, tuy nhiên cần đối chiếu thêm hit@1 (" + String.format(Locale.ROOT, "%.2f%%", overall.hitAt1() * 100.0) + ") và MRR (" + String.format(Locale.ROOT, "%.4f", overall.mrr()) + ") khi tăng số lượng tài liệu trong dự án.");
        }
        if (!threshold.separable()) {
            recs.add("Điểm top_score của câu bẫy và câu thường chưa tách biệt rõ ràng: tầng Chat không nên chỉ chặn cứng theo ngưỡng cosine mà cần hướng dẫn prompt từ chối trả lời khi ngữ cảnh không chứa thông tin được hỏi.");
        }
        return recs;
    }

    /**
     * Xuất nội dung báo cáo Markdown đầy đủ theo quy chuẩn mục 3.6.
     */
    public String renderMarkdown(SearchEvalReport report) {
        RunMetadata m = report.metadata();
        StringBuilder sb = new StringBuilder();

        sb.append("# Báo cáo đánh giá chất lượng tìm kiếm tài liệu (Search Evaluation)\n\n");
        sb.append("> **Nguồn bộ câu hỏi:** ").append(m.questionSourceLabel())
                .append(" | **Số tài liệu trong chỉ mục:** ").append(m.documentCount())
                .append(" tài liệu (").append(m.chunkCount()).append(" chunks)\n\n");

        sb.append("## 1. Thông tin lần chạy\n\n");
        sb.append("- **Ngày chạy:** `").append(m.runTimestamp()).append("`\n");
        sb.append("- **Mô hình embedding:** `").append(m.embeddingModel()).append("`\n");
        sb.append("- **Vector DB:** `").append(m.vectorDbName()).append("`\n");
        sb.append("- **Nguồn dữ liệu (`search.source`):** `").append(m.searchSource()).append("`\n");
        sb.append("- **Project ID / Commit SHA:** `projectId=").append(m.projectId())
                .append("`, `commit_sha=").append(m.commitSha()).append("`\n");
        sb.append("- **Số tài liệu / Tổng số chunk:** ").append(m.documentCount())
                .append(" tài liệu / ").append(m.chunkCount()).append(" chunks\n");
        sb.append("- **Ngưỡng tách chunk (`search.chunk.max-chars`):** ").append(m.maxChars()).append(" ký tự\n");
        sb.append("- **Top-k đánh giá (`k`):** ").append(m.topK()).append("\n\n");

        sb.append("## 2. Bảng chỉ số chất lượng (Tổng & Theo loại câu)\n\n");
        sb.append("| Nhóm câu hỏi | Số câu | Hit@1 | Hit@3 | Hit@5 | MRR | Full Coverage@5 |\n");
        sb.append("| --- | ---: | ---: | ---: | ---: | ---: | ---: |\n");
        appendMetricRow(sb, "**Tổng (tất cả câu tính điểm)**", report.overallMetrics());
        for (Map.Entry<String, MetricGroup> e : report.metricsByType().entrySet()) {
            appendMetricRow(sb, "`" + e.getKey() + "`", e.getValue());
        }
        sb.append("\n");

        sb.append("## 3. Phân tích điểm số & Câu bẫy (Trap Questions)\n\n");
        sb.append("### 3.1 Phân bố `top_score` (Nhỏ nhất / Trung vị / Lớn nhất)\n\n");
        sb.append("| Nhóm câu hỏi | Số câu | Min `top_score` | Median `top_score` | Max `top_score` |\n");
        sb.append("| --- | ---: | ---: | ---: | ---: |\n");
        ScoreSummary norm = report.normalScoreDistribution();
        ScoreSummary trap = report.trapScoreDistribution();
        sb.append(String.format(Locale.ROOT, "| Câu thường (có đáp án) | %d | %.4f | %.4f | %.4f |\n",
                norm.count(), norm.min(), norm.median(), norm.max()));
        sb.append(String.format(Locale.ROOT, "| Câu bẫy (`trap`) | %d | %.4f | %.4f | %.4f |\n\n",
                trap.count(), trap.min(), trap.median(), trap.max()));
        sb.append("- **Đánh giá ngưỡng tách nhóm:** ").append(report.thresholdSuggestion().note()).append("\n\n");

        sb.append("### 3.2 Chi tiết kết quả trên các câu bẫy (không tính trúng/trượt)\n\n");
        sb.append("| ID | Câu hỏi bẫy | `top_score` | `doc_id` đứng đầu | Tiêu đề tài liệu đứng đầu |\n");
        sb.append("| --- | --- | ---: | --- | --- |\n");
        for (TrapResult tr : report.trapResults()) {
            sb.append(String.format(Locale.ROOT, "| %s | %s | %.4f | `%s` | %s |\n",
                    tr.id(), escapeMd(tr.question()), tr.topScore(), tr.topDocId(), escapeMd(tr.topDocTitle())));
        }
        sb.append("\n");

        sb.append("## 4. So sánh với lần đo trước\n\n");
        PreviousEvalSummary prev = report.previousRun();
        if (prev == null) {
            sb.append("_Chưa có báo cáo lần đo trước trong thư mục `eval/results/`._\n\n");
        } else {
            sb.append("> **Lưu ý:** Lần đo trước (`").append(prev.fileName())
                    .append("`) được thực hiện trên dữ liệu mẫu nhỏ (chỉ có ")
                    .append(prev.documentCount())
                    .append(" tài liệu) nên số liệu kém tin cậy, chỉ dùng để đối chiếu tương đối.\n\n");
            sb.append("| Chỉ số | Lần đo trước (`").append(prev.fileName()).append("`) | Lần đo này |\n");
            sb.append("| --- | ---: | ---: |\n");
            sb.append("| Số tài liệu | ").append(prev.documentCount()).append(" | ").append(m.documentCount()).append(" |\n");
            sb.append("| Số chunk | ").append(prev.chunkCount() != null ? prev.chunkCount() : "N/A")
                    .append(" | ").append(m.chunkCount()).append(" |\n");
            sb.append("| Mô hình embedding | `").append(prev.embeddingInfo()).append("` | `").append(m.embeddingModel()).append("` |\n");
            sb.append("| Hit@1 | ").append(formatOptRate(prev.hitAt1()))
                    .append(" | ").append(formatOptRate(report.overallMetrics().hitAt1())).append(" |\n");
            sb.append("| Hit@3 | ").append(formatOptRate(prev.hitAt3()))
                    .append(" | ").append(formatOptRate(report.overallMetrics().hitAt3())).append(" |\n");
            sb.append("| Hit@5 | ").append(formatOptRate(prev.hitAt5()))
                    .append(" | ").append(formatOptRate(report.overallMetrics().hitAt5())).append(" |\n");
            sb.append("| MRR | ").append(prev.mrr() != null ? String.format(Locale.ROOT, "%.4f", prev.mrr()) : "N/A")
                    .append(" | ").append(String.format(Locale.ROOT, "%.4f", report.overallMetrics().mrr())).append(" |\n");
            sb.append("| Full Coverage@5 (`multi_file`) | ").append(formatOptRate(prev.multiFileFullCoverageAt5()))
                    .append(" | ").append(formatOptRate(report.overallMetrics().fullCoverageAt5())).append(" |\n\n");
        }

        sb.append("## 5. Phân tích câu trượt (`Hit@5 == false`)\n\n");
        if (report.missedQuestions().isEmpty()) {
            sb.append("_Không có câu hỏi tính điểm nào bị trượt ở ngưỡng Top-5._\n\n");
        } else {
            sb.append("### 5.1 Bảng tổng hợp câu trượt và nguyên nhân\n\n");
            sb.append("| ID | Loại | Câu hỏi | `expected_doc_ids` | Gợi ý nguyên nhân tự động | Nguyên nhân thật (người đọc điền) |\n");
            sb.append("| --- | --- | --- | --- | --- | --- |\n");
            for (MissedQuestionAnalysis mq : report.missedQuestions()) {
                String reasonsStr = mq.suggestedReasons().isEmpty()
                        ? "_(chưa khớp mẫu tự động)_"
                        : mq.suggestedReasons().stream().map(r -> "`" + r + "`").collect(Collectors.joining(", "));
                sb.append("| ").append(mq.id())
                        .append(" | `").append(mq.type()).append("`")
                        .append(" | ").append(escapeMd(mq.question()))
                        .append(" | `").append(mq.expectedDocIds()).append("`")
                        .append(" | ").append(reasonsStr)
                        .append(" | ").append(mq.humanVerifiedReason() != null ? mq.humanVerifiedReason() : "").append(" |\n");
            }
            sb.append("\n### 5.2 Chi tiết Top-5 trả về cho từng câu trượt\n\n");
            for (MissedQuestionAnalysis mq : report.missedQuestions()) {
                sb.append("#### ").append(mq.id()).append(" (`").append(mq.type()).append("`): ")
                        .append(mq.question()).append("\n");
                sb.append("- **Tài liệu mong đợi:** `").append(mq.expectedDocIds()).append("`");
                if (!mq.expectedSpecKeyContains().isEmpty()) {
                    sb.append(" | **`spec_key` chứa:** `").append(mq.expectedSpecKeyContains()).append("`");
                }
                sb.append("\n- **Gợi ý nguyên nhân tự động:** ")
                        .append(mq.suggestedReasons().isEmpty() ? "_(chưa xác định tự động)_" : mq.suggestedReasons())
                        .append("\n");
                sb.append("- **Nguyên nhân thật (người đọc tự điền):** `........................................`\n\n");
                sb.append("| Hạng | `chunk_id` | `doc_id` | `spec_key` | Điểm | 150 ký tự đầu của văn bản |\n");
                sb.append("| ---: | --- | --- | --- | ---: | --- |\n");
                for (ReturnedChunkSummary rc : mq.top5()) {
                    sb.append(String.format(Locale.ROOT, "| %d | `%s` | `%s` | `%s` | %.4f | %s |\n",
                            rc.rank(),
                            rc.chunkId(),
                            rc.docId(),
                            escapeMd(rc.specKey()),
                            rc.score(),
                            escapeMd(rc.textPreview150())));
                }
                sb.append("\n");
            }
        }

        sb.append("### 5.3 Thống kê số câu trượt theo nhóm nguyên nhân tự động\n\n");
        sb.append("| Nhóm nguyên nhân gợi ý | Số câu trượt |\n");
        sb.append("| --- | ---: |\n");
        for (Map.Entry<String, Integer> entry : report.missedByReasonGroup().entrySet()) {
            sb.append("| `").append(entry.getKey()).append("` | ").append(entry.getValue()).append(" |\n");
        }
        sb.append("\n");

        sb.append("## 6. Đề xuất\n\n");
        for (String rec : report.recommendations()) {
            sb.append("- ").append(rec).append("\n");
        }

        return sb.toString();
    }

    private void appendMetricRow(StringBuilder sb, String label, MetricGroup g) {
        String covCell = g.fullCoverageAt5() != null
                ? String.format(Locale.ROOT, "%.2f%% (%d)", g.fullCoverageAt5() * 100.0, g.fullCoverageCount())
                : "N/A";
        sb.append(String.format(Locale.ROOT,
                "| %s | %d | %.2f%% (%d/%d) | %.2f%% (%d/%d) | %.2f%% (%d/%d) | %.4f | %s |\n",
                label,
                g.count(),
                g.hitAt1() * 100.0, g.hitsAt1(), g.count(),
                g.hitAt3() * 100.0, g.hitsAt3(), g.count(),
                g.hitAt5() * 100.0, g.hitsAt5(), g.count(),
                g.mrr(),
                covCell));
    }

    private static String formatOptRate(Double rate) {
        if (rate == null) {
            return "N/A";
        }
        return String.format(Locale.ROOT, "%.2f%%", rate * 100.0);
    }

    private static String escapeMd(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }
}
