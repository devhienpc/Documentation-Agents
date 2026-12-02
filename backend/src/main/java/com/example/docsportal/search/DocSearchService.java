package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Dịch vụ cung cấp công cụ {@code tim_trong_tai_lieu(cau_hoi)} phục vụ hỏi đáp tài liệu kỹ thuật.
 */
@Service
public class DocSearchService {

    private static final int DEFAULT_K = 5;

    private final EmbeddingService embeddingService;
    private final VectorStore vectorStore;
    private final DocumentSource documentSource;

    public DocSearchService(
            EmbeddingService embeddingService,
            VectorStore vectorStore,
            DocumentSource documentSource
    ) {
        this.embeddingService = embeddingService;
        this.vectorStore = vectorStore;
        this.documentSource = documentSource;
    }

    /**
     * Thông tin tóm tắt của một node trong code_map gắn với tài liệu.
     */
    public record NodeSummary(String nodeId, String name, String filePath, int startLine, int endLine) {
    }

    /**
     * Một kết quả trả về từ {@link #timTrongTaiLieu}.
     */
    public record DocSearchResult(
            String chunkId,
            String docId,
            String docTitle,
            String specKey,
            String text,
            double score,
            List<String> sourceNodeIds,
            List<NodeSummary> nodes
    ) {
    }

    /**
     * Tìm top-k đoạn tài liệu liên quan nhất (mặc định k = 5).
     */
    public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi) {
        return timTrongTaiLieu(projectId, commitSha, cauHoi, DEFAULT_K);
    }

    /**
     * Tìm top-k đoạn tài liệu liên quan nhất tới {@code cauHoi}, kèm thông tin node từ {@code code_map} nếu có.
     */
    public List<DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi, int k) {
        if (cauHoi == null || cauHoi.isBlank()) {
            throw new IllegalArgumentException("Câu hỏi không được để trống");
        }
        int topK = k > 0 ? k : DEFAULT_K;

        float[] queryVector = embeddingService.embed(cauHoi);
        List<VectorSearchHit> hits = vectorStore.search(
                queryVector,
                topK,
                new VectorFilter(projectId, commitSha, null)
        );

        Map<String, CodeMapNode> nodeIndex = documentSource.loadNodes(projectId, commitSha).stream()
                .filter(n -> n != null && n.nodeId() != null)
                .collect(Collectors.toMap(CodeMapNode::nodeId, Function.identity(), (a, b) -> a));

        List<DocSearchResult> results = new ArrayList<>(hits.size());
        for (VectorSearchHit hit : hits) {
            Chunk c = hit.chunk();
            List<String> sourceNodeIds = c.sourceNodeIds() != null ? c.sourceNodeIds() : List.of();
            List<NodeSummary> matchedNodes = new ArrayList<>();
            for (String nodeId : sourceNodeIds) {
                CodeMapNode node = nodeIndex.get(nodeId);
                if (node != null) {
                    matchedNodes.add(new NodeSummary(
                            node.nodeId(),
                            node.name(),
                            node.filePath(),
                            node.startLine(),
                            node.endLine()
                    ));
                }
            }
            results.add(new DocSearchResult(
                    c.chunkId(),
                    c.docId(),
                    c.docTitle(),
                    c.specKey(),
                    c.text(),
                    hit.score(),
                    sourceNodeIds,
                    matchedNodes
            ));
        }
        return results;
    }
}
