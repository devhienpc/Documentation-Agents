package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    public SearchFacade(
            EmbeddingService embeddingService,
            VectorStore vectorStore,
            DocumentSource documentSource,
            NodeSearchService nodeSearchService
    ) {
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.documentSource = documentSource;
        this.nodeSearchService = nodeSearchService;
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

        Map<String, String> docPathFallback = null;
        boolean needsDocPathFallback = vectorHits.stream()
                .anyMatch(h -> h.chunk().docPath() == null || h.chunk().docPath().isBlank());
        if (needsDocPathFallback) {
            docPathFallback = documentSource.loadDocuments(projectId, cleanSha).stream()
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

            List<NodeRef> sourceNodes = new ArrayList<>();
            List<String> rawNodeIds = c.sourceNodeIds() != null ? c.sourceNodeIds() : List.of();
            for (String nodeId : rawNodeIds) {
                if (nodeId == null || nodeId.isBlank()) {
                    continue;
                }
                CodeMapNode node = nodeIndex.get(nodeId);
                if (node == null) {
                    log.warn("Node '{}' trong source_node_ids của tài liệu '{}' (chunk '{}') không tồn tại trong code_map [project={}, commit={}], bỏ qua khỏi sourceNodes.",
                            nodeId, c.docId(), c.chunkId(), projectId, cleanSha);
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

            results.add(new DocHit(
                    c.chunkId(),
                    c.docId(),
                    c.docTitle(),
                    docPath,
                    c.specKey(),
                    c.text(),
                    hit.score(),
                    sourceNodes
            ));
        }
        return results;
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
