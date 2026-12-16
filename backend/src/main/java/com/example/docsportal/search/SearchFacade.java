package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Mặt tiền (Facade) DUY NHẤT cung cấp kết quả tìm kiếm tài liệu, tra cứu node mã nguồn,
 * và định dạng khối ngữ cảnh ổn định cho tầng Chat v1.
 */
@Service
public class SearchFacade {

    private static final Logger log = LoggerFactory.getLogger(SearchFacade.class);
    public static final int DEFAULT_K = 5;

    private final EmbeddingService embeddingService;
    private final VectorStore vectorStore;
    private final DocumentSource documentSource;
    private final NodeSearchService nodeSearchService;
    private final boolean expandCallsEnabled;
    private final int expandCallsSeedTop;
    private final double expandCallsDecay;
    private final int expandCallsMaxExtra;

    public SearchFacade(
            EmbeddingService embeddingService,
            VectorStore vectorStore,
            DocumentSource documentSource,
            NodeSearchService nodeSearchService
    ) {
        this(embeddingService, vectorStore, documentSource, nodeSearchService, false, 3, 0.8, 3);
    }

    @Autowired
    public SearchFacade(
            EmbeddingService embeddingService,
            VectorStore vectorStore,
            DocumentSource documentSource,
            NodeSearchService nodeSearchService,
            @Value("${search.expand-calls.enabled:false}") boolean expandCallsEnabled,
            @Value("${search.expand-calls.seed-top:3}") int expandCallsSeedTop,
            @Value("${search.expand-calls.decay:0.8}") double expandCallsDecay,
            @Value("${search.expand-calls.max-extra:3}") int expandCallsMaxExtra
    ) {
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.documentSource = documentSource;
        this.nodeSearchService = nodeSearchService;
        this.expandCallsEnabled = expandCallsEnabled;
        this.expandCallsSeedTop = expandCallsSeedTop;
        this.expandCallsDecay = expandCallsDecay;
        this.expandCallsMaxExtra = expandCallsMaxExtra;
    }

    /**
     * Tìm top-5 đoạn tài liệu liên quan nhất tới {@code query}.
     */
    public List<DocHit> searchDocs(Long projectId, String commitSha, String query) {
        return searchDocs(projectId, commitSha, query, DEFAULT_K);
    }

    /**
     * Tìm top-k đoạn tài liệu liên quan nhất tới {@code query} (k mặc định 5 nếu <= 0),
     * đính kèm danh sách {@link NodeRef} đầy đủ lấy từ {@code source_node_ids}.
     */
    public List<DocHit> searchDocs(Long projectId, String commitSha, String query, int k) {
        validateScope(projectId, commitSha);
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Câu hỏi tìm kiếm không được để trống");
        }
        int topK = k > 0 ? k : DEFAULT_K;
        String cleanSha = commitSha.trim();

        float[] queryVector = embeddingService.embed(query.trim());
        List<VectorSearchHit> vectorHits = vectorStore.search(
                queryVector,
                topK,
                new VectorFilter(projectId, cleanSha, null)
        );
        if (vectorHits.isEmpty()) {
            return List.of();
        }

        Map<String, CodeMapNode> nodeIndex = documentSource.loadNodes(projectId, cleanSha).stream()
                .filter(n -> n != null && n.nodeId() != null)
                .collect(Collectors.toMap(CodeMapNode::nodeId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        List<DocumentDto> loadedDocuments = null;
        Map<String, String> docPathFallback = null;
        boolean needsDocPathFallback = vectorHits.stream()
                .anyMatch(h -> h.chunk().docPath() == null || h.chunk().docPath().isBlank());
        if (needsDocPathFallback) {
            loadedDocuments = documentSource.loadDocuments(projectId, cleanSha);
            docPathFallback = loadedDocuments.stream()
                    .filter(d -> d != null && d.docId() != null)
                    .collect(Collectors.toMap(
                            DocumentDto::docId,
                            d -> d.path() != null ? d.path() : "",
                            (a, b) -> a,
                            LinkedHashMap::new
                    ));
        }

        List<DocHit> results = new ArrayList<>(vectorHits.size());
        for (VectorSearchHit hit : vectorHits) {
            Chunk c = hit.chunk();
            String docPath = (c.docPath() != null && !c.docPath().isBlank())
                    ? c.docPath()
                    : (docPathFallback != null ? docPathFallback.getOrDefault(c.docId(), "") : "");

            List<NodeRef> sourceNodes = resolveSourceNodes(c.sourceNodeIds(), c.docId(), c.chunkId(), nodeIndex, projectId, cleanSha);

            results.add(new DocHit(
                    c.chunkId(),
                    c.docId(),
                    c.docTitle(),
                    docPath,
                    c.specKey(),
                    c.text(),
                    hit.score(),
                    sourceNodes,
                    false
            ));
        }

        if (expandCallsEnabled && expandCallsSeedTop > 0 && expandCallsMaxExtra > 0 && !results.isEmpty()) {
            results = expandByCallGraph(projectId, cleanSha, topK, results, nodeIndex, loadedDocuments);
        }
        return results;
    }

    private List<NodeRef> resolveSourceNodes(
            List<String> rawNodeIds,
            String docId,
            String chunkId,
            Map<String, CodeMapNode> nodeIndex,
            Long projectId,
            String cleanSha
    ) {
        List<NodeRef> sourceNodes = new ArrayList<>();
        if (rawNodeIds == null) {
            return sourceNodes;
        }
        for (String nodeId : rawNodeIds) {
            if (nodeId == null || nodeId.isBlank()) {
                continue;
            }
            CodeMapNode node = nodeIndex.get(nodeId);
            if (node == null) {
                log.warn("Node '{}' trong source_node_ids của tài liệu '{}' (chunk '{}') không tồn tại trong code_map [project={}, commit={}], bỏ qua khỏi sourceNodes.",
                        nodeId, docId, chunkId, projectId, cleanSha);
                continue;
            }
            int startLine = node.startLine() != null ? node.startLine() : 0;
            int endLine = node.endLine() != null ? node.endLine() : 0;
            sourceNodes.add(new NodeRef(
                    node.nodeId(),
                    node.name(),
                    node.filePath(),
                    startLine,
                    endLine,
                    true
            ));
        }
        return sourceNodes;
    }

    private List<DocHit> expandByCallGraph(
            Long projectId,
            String cleanSha,
            int topK,
            List<DocHit> initialResults,
            Map<String, CodeMapNode> nodeIndex,
            List<DocumentDto> preloadedDocuments
    ) {
        Map<String, List<CallRef>> callsByCaller = documentSource.loadNodeCalls(projectId, cleanSha);
        if (callsByCaller == null || callsByCaller.isEmpty()) {
            return initialResults;
        }

        // Xây dựng đồ thị gọi hàm 2 chiều (chỉ lấy các lời gọi đã resolved, độ sâu 1)
        Map<String, Set<String>> neighborsByNode = new LinkedHashMap<>();
        for (Map.Entry<String, List<CallRef>> entry : callsByCaller.entrySet()) {
            String callerId = entry.getKey();
            if (callerId == null || callerId.isBlank() || entry.getValue() == null) {
                continue;
            }
            for (CallRef ref : entry.getValue()) {
                if (ref == null || !ref.resolved() || ref.calleeNodeId() == null || ref.calleeNodeId().isBlank()) {
                    continue;
                }
                String calleeId = ref.calleeNodeId();
                neighborsByNode.computeIfAbsent(callerId, ignored -> new LinkedHashSet<>()).add(calleeId);
                neighborsByNode.computeIfAbsent(calleeId, ignored -> new LinkedHashSet<>()).add(callerId);
            }
        }
        if (neighborsByNode.isEmpty()) {
            return initialResults;
        }

        List<DocumentDto> allDocs = preloadedDocuments != null
                ? preloadedDocuments
                : documentSource.loadDocuments(projectId, cleanSha);
        Map<String, DocumentDto> docById = new LinkedHashMap<>();
        Map<String, List<DocumentDto>> docsByNodeId = new LinkedHashMap<>();
        for (DocumentDto doc : allDocs) {
            if (doc == null || doc.docId() == null) {
                continue;
            }
            docById.put(doc.docId(), doc);
            if (doc.sourceNodeIds() != null) {
                for (String nodeId : doc.sourceNodeIds()) {
                    if (nodeId != null && !nodeId.isBlank()) {
                        docsByNodeId.computeIfAbsent(nodeId, ignored -> new ArrayList<>()).add(doc);
                    }
                }
            }
        }

        Set<String> seenChunkIds = new LinkedHashSet<>();
        Set<String> seenDocIds = new LinkedHashSet<>();
        for (DocHit hit : initialResults) {
            seenChunkIds.add(hit.chunkId());
            seenDocIds.add(hit.docId());
        }

        int seedLimit = Math.min(expandCallsSeedTop, initialResults.size());
        Map<String, Double> expandedDocScores = new LinkedHashMap<>();
        for (int i = 0; i < seedLimit; i++) {
            DocHit seed = initialResults.get(i);
            double candidateScore = seed.score() * expandCallsDecay;
            for (NodeRef nodeRef : seed.sourceNodes()) {
                Set<String> neighborNodes = neighborsByNode.get(nodeRef.nodeId());
                if (neighborNodes == null) {
                    continue;
                }
                for (String neighborNodeId : neighborNodes) {
                    List<DocumentDto> relatedDocs = docsByNodeId.get(neighborNodeId);
                    if (relatedDocs == null) {
                        continue;
                    }
                    for (DocumentDto doc : relatedDocs) {
                        if (seenDocIds.contains(doc.docId())) {
                            continue;
                        }
                        Double existing = expandedDocScores.get(doc.docId());
                        if (existing == null || candidateScore > existing) {
                            expandedDocScores.put(doc.docId(), candidateScore);
                        }
                    }
                }
            }
        }

        if (expandedDocScores.isEmpty()) {
            return initialResults;
        }

        // Sắp xếp tài liệu mở rộng theo điểm giảm dần và giới hạn số lượng tối đa
        int maxTotal = topK + expandCallsMaxExtra;
        int maxAdditional = Math.max(0, Math.min(expandCallsMaxExtra, maxTotal - initialResults.size()));
        if (maxAdditional == 0) {
            return initialResults;
        }

        Map<String, Chunk> representativeByDoc = selectRepresentativeChunks(projectId, cleanSha, expandedDocScores.keySet(), seenChunkIds, docById);
        List<Map.Entry<String, Double>> sortedCandidates = expandedDocScores.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder()))
                .toList();

        List<DocHit> merged = new ArrayList<>(initialResults);
        int added = 0;
        for (Map.Entry<String, Double> entry : sortedCandidates) {
            if (added >= maxAdditional || merged.size() >= maxTotal) {
                break;
            }
            String docId = entry.getKey();
            Chunk rep = representativeByDoc.get(docId);
            if (rep == null || seenChunkIds.contains(rep.chunkId())) {
                continue;
            }
            seenChunkIds.add(rep.chunkId());
            seenDocIds.add(docId);

            DocumentDto docMeta = docById.get(docId);
            String docPath = (rep.docPath() != null && !rep.docPath().isBlank())
                    ? rep.docPath()
                    : (docMeta != null && docMeta.path() != null ? docMeta.path() : "");
            List<NodeRef> sourceNodes = resolveSourceNodes(rep.sourceNodeIds(), rep.docId(), rep.chunkId(), nodeIndex, projectId, cleanSha);
            merged.add(new DocHit(
                    rep.chunkId(),
                    rep.docId(),
                    rep.docTitle(),
                    docPath,
                    rep.specKey(),
                    rep.text(),
                    entry.getValue(),
                    sourceNodes,
                    true
            ));
            added++;
        }

        merged.sort(Comparator.comparingDouble(DocHit::score).reversed()
                .thenComparing(DocHit::expanded));
        return merged;
    }

    private Map<String, Chunk> selectRepresentativeChunks(
            Long projectId,
            String cleanSha,
            Set<String> targetDocIds,
            Set<String> seenChunkIds,
            Map<String, DocumentDto> docById
    ) {
        Map<String, Chunk> bestByDoc = new LinkedHashMap<>();
        List<Chunk> allChunks = vectorStore.findAllChunks(projectId, cleanSha);
        if (allChunks != null) {
            for (Chunk c : allChunks) {
                if (c == null || !targetDocIds.contains(c.docId()) || seenChunkIds.contains(c.chunkId())) {
                    continue;
                }
                if (!projectId.equals(c.projectId()) || !cleanSha.equals(c.commitSha())) {
                    continue;
                }
                Chunk current = bestByDoc.get(c.docId());
                if (current == null || compareChunkOrder(c, current) < 0) {
                    bestByDoc.put(c.docId(), c);
                }
            }
        }

        for (String docId : targetDocIds) {
            if (bestByDoc.containsKey(docId)) {
                continue;
            }
            DocumentDto doc = docById.get(docId);
            if (doc == null || doc.specs() == null || doc.specs().isEmpty()) {
                continue;
            }
            SpecItem firstSpec = doc.specs().get(0);
            String specKey = firstSpec.key() != null ? firstSpec.key() : "";
            String specVal = firstSpec.value() != null ? firstSpec.value() : "";
            String text = specKey.isBlank() ? specVal : specKey + ": " + specVal;
            String chunkId = docId + "#0#0";
            if (!seenChunkIds.contains(chunkId)) {
                bestByDoc.put(docId, new Chunk(
                        chunkId,
                        projectId,
                        cleanSha,
                        docId,
                        doc.title() != null ? doc.title() : docId,
                        doc.path() != null ? doc.path() : "",
                        specKey,
                        0,
                        0,
                        doc.sourceNodeIds(),
                        text,
                        Chunk.computeContentHash(text)
                ));
            }
        }
        return bestByDoc;
    }

    private static int compareChunkOrder(Chunk a, Chunk b) {
        int posCmp = Integer.compare(a.position(), b.position());
        return posCmp != 0 ? posCmp : Integer.compare(a.part(), b.part());
    }

    /**
     * Tìm kiếm node theo tên hàm ({@code EXACT | PREFIX | CONTAINS}), có tùy chọn lọc theo {@code filePathFilter}.
     */
    public List<NodeHit> findNodes(Long projectId, String commitSha, String name, String filePathFilter, int limit) {
        validateScope(projectId, commitSha);
        return nodeSearchService.findNodeHits(projectId, commitSha, name, filePathFilter, limit);
    }

    /**
     * Tìm kiếm danh sách node theo một phần đường dẫn file ({@code pathPart}).
     */
    public List<NodeHit> findNodesByFile(Long projectId, String commitSha, String pathPart, int limit) {
        validateScope(projectId, commitSha);
        return nodeSearchService.findNodeHitsByFile(projectId, commitSha, pathPart, limit);
    }

    /**
     * Ghép danh sách {@link DocHit} thành khối văn bản ngữ cảnh hoàn chỉnh để đưa vào prompt cho LLM.
     * <ul>
     *     <li>Mỗi mục gồm: tiêu đề tài liệu, tên mục ({@code specKey}), nội dung, và danh sách hàm liên quan
     *         theo đúng định dạng {@code tên hàm (file_path:start_line-end_line)}.</li>
     *     <li>Số dòng lấy NGUYÊN từ {@link NodeRef}, tuyệt đối không tự suy ra hay làm tròn.</li>
     *     <li>Cắt theo {@code maxChars} đúng ở ranh giới mục, không bao giờ cắt giữa một mục;
     *         nếu có mục bị lược bỏ thì thêm dòng {@code (còn n kết quả bị lược)}.</li>
     * </ul>
     */
    public String formatContext(List<DocHit> hits, int maxChars) {
        if (hits == null || hits.isEmpty()) {
            return "";
        }
        if (maxChars <= 0) {
            return "(còn " + hits.size() + " kết quả bị lược)";
        }

        List<String> formattedItems = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            formattedItems.add(formatSingleHit(i + 1, hits.get(i)));
        }

        String fullJoined = String.join("\n\n", formattedItems);
        if (fullJoined.length() <= maxChars) {
            return fullJoined;
        }

        int total = formattedItems.size();
        for (int keepCount = total - 1; keepCount >= 1; keepCount--) {
            int omitted = total - keepCount;
            String footer = "(còn " + omitted + " kết quả bị lược)";
            String prefix = String.join("\n\n", formattedItems.subList(0, keepCount));
            if (prefix.length() + 1 + footer.length() <= maxChars) {
                return prefix + "\n" + footer;
            }
        }

        return "(còn " + total + " kết quả bị lược)";
    }

    private String formatSingleHit(int index, DocHit hit) {
        StringBuilder sb = new StringBuilder();
        sb.append("[").append(index).append("] Tài liệu: ")
                .append(hit.docTitle() != null ? hit.docTitle() : hit.docId());
        if (hit.docPath() != null && !hit.docPath().isBlank()) {
            sb.append(" (").append(hit.docPath()).append(")");
        }
        if (hit.expanded()) {
            sb.append(" (liên quan qua lời gọi hàm)");
        }
        sb.append("\nMục: ").append(hit.specKey() != null ? hit.specKey() : "");
        sb.append("\nNội dung:\n").append(hit.text() != null ? hit.text() : "");
        sb.append("\nHàm liên quan: ");

        List<NodeRef> nodes = hit.sourceNodes();
        if (nodes == null || nodes.isEmpty()) {
            sb.append("(không có)");
        } else {
            for (int i = 0; i < nodes.size(); i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                NodeRef n = nodes.get(i);
                sb.append(n.name())
                        .append(" (")
                        .append(n.filePath())
                        .append(":")
                        .append(n.startLine())
                        .append("-")
                        .append(n.endLine())
                        .append(")");
            }
        }
        return sb.toString();
    }

    private void validateScope(Long projectId, String commitSha) {
        if (projectId == null) {
            throw new IllegalArgumentException("projectId không được null");
        }
        if (commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException("commitSha không được để trống");
        }
    }
}
