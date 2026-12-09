package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tập hợp 3 công cụ tra cứu mã nguồn & tài liệu (Tuần 3 - có Unit Test, chưa bật trong Chat v1).
 */
@Service
public class ChatToolsService {

    public static final int DEFAULT_CALL_DEPTH = 1;

    private final DocSearchService docSearchService;
    private final DocumentSource documentSource;
    private final SourceFileRepository sourceFileRepository;

    public ChatToolsService(
            DocSearchService docSearchService,
            DocumentSource documentSource,
            SourceFileRepository sourceFileRepository
    ) {
        this.docSearchService = docSearchService;
        this.documentSource = documentSource;
        this.sourceFileRepository = sourceFileRepository;
    }

    public record LinkedNodeCall(
            int depth,
            String callerNodeId,
            String calleeNodeId,
            String name,
            String filePath,
            Integer startLine,
            Integer endLine,
            String status
    ) {}

    public record LinkedFileResult(
            boolean found,
            String error,
            CodeMapNode rootNode,
            int maxDepth,
            List<LinkedNodeCall> calls
    ) {}

    public record SourceCodeLinesResult(
            boolean found,
            String error,
            String commitSha,
            String filePath,
            int startLine,
            int endLine,
            int totalLines,
            String numberedCode
    ) {}

    /**
     * Công cụ 1: Tìm kiếm trong tài liệu specs theo câu hỏi.
     */
    public List<DocSearchService.DocSearchResult> timTrongTaiLieu(Long projectId, String commitSha, String cauHoi) {
        return docSearchService.timTrongTaiLieu(projectId, commitSha, cauHoi, 5);
    }

    /**
     * Công cụ 2: Xem file liên kết từ một node_id, đi theo danh sách calls với độ sâu mặc định = 1.
     */
    public LinkedFileResult xemFileLienKet(Long projectId, String commitSha, String nodeId) {
        return xemFileLienKet(projectId, commitSha, nodeId, DEFAULT_CALL_DEPTH);
    }

    public LinkedFileResult xemFileLienKet(Long projectId, String commitSha, String nodeId, int depth) {
        if (nodeId == null || nodeId.isBlank()) {
            return new LinkedFileResult(false, "node_id không được để trống", null, depth, List.of());
        }
        int safeDepth = Math.max(1, depth);

        Map<String, CodeMapNode> index = documentSource.loadNodes(projectId, commitSha).stream()
                .filter(n -> n != null && n.nodeId() != null)
                .collect(Collectors.toMap(
                        CodeMapNode::nodeId,
                        Function.identity(),
                        (a, b) -> a,
                        LinkedHashMap::new
                ));

        CodeMapNode root = index.get(nodeId.trim());
        if (root == null) {
            return new LinkedFileResult(false, "Không tìm thấy node_id: " + nodeId, null, safeDepth, List.of());
        }

        List<LinkedNodeCall> traversedCalls = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        visited.add(root.nodeId());

        record QueueItem(CodeMapNode node, int currentDepth) {}
        Queue<QueueItem> queue = new ArrayDeque<>();
        queue.add(new QueueItem(root, 0));

        while (!queue.isEmpty()) {
            QueueItem current = queue.poll();
            if (current.currentDepth() >= safeDepth) {
                continue;
            }
            int nextDepth = current.currentDepth() + 1;
            for (String calleeId : current.node().calls()) {
                if (calleeId == null || calleeId.isBlank()) {
                    continue;
                }
                CodeMapNode callee = index.get(calleeId);
                if (callee == null) {
                    traversedCalls.add(new LinkedNodeCall(
                            nextDepth, current.node().nodeId(), calleeId,
                            null, null, null, null, "unparsed"
                    ));
                } else {
                    traversedCalls.add(new LinkedNodeCall(
                            nextDepth, current.node().nodeId(), callee.nodeId(),
                            callee.name(), callee.filePath(), callee.startLine(), callee.endLine(), "analyzed"
                    ));
                    if (visited.add(callee.nodeId())) {
                        queue.add(new QueueItem(callee, nextDepth));
                    }
                }
            }
        }

        return new LinkedFileResult(true, null, root, safeDepth, traversedCalls);
    }

    /**
     * Công cụ 3: Đọc lại dòng code gốc từ bảng source_files theo projectId, commitSha, filePath và khoảng dòng.
     */
    public SourceCodeLinesResult docLaiDongCodeGoc(
            Long projectId,
            String commitSha,
            String filePath,
            int startLine,
            int endLine
    ) {
        if (projectId == null) {
            return new SourceCodeLinesResult(false, "projectId không được null", commitSha, filePath, startLine, endLine, 0, "");
        }
        String cleanPath = normalizePath(filePath);
        if (cleanPath.isBlank()) {
            return new SourceCodeLinesResult(false, "file_path không được để trống", commitSha, filePath, startLine, endLine, 0, "");
        }

        String effectiveCommit = resolveCommitSha(projectId, commitSha);
        if (effectiveCommit == null || effectiveCommit.isBlank()) {
            return new SourceCodeLinesResult(false, "Không xác định được commit_sha cho projectId=" + projectId, null, cleanPath, startLine, endLine, 0, "");
        }

        var storedOpt = sourceFileRepository.findFileContent(projectId, effectiveCommit, cleanPath);
        if (storedOpt.isEmpty()) {
            return new SourceCodeLinesResult(false, "Không tìm thấy file trong source_files: " + cleanPath, effectiveCommit, cleanPath, startLine, endLine, 0, "");
        }

        SourceFileRepository.StoredSourceFile stored = storedOpt.get();
        String normalized = (stored.content() == null ? "" : stored.content()).replace("\r\n", "\n");
        String[] allLines = normalized.split("\n", -1);
        int totalLines = stored.totalLines() > 0 ? stored.totalLines() : allLines.length;

        if (totalLines == 0) {
            return new SourceCodeLinesResult(true, null, effectiveCommit, cleanPath, 1, 0, 0, "");
        }

        int safeStart = Math.max(1, Math.min(startLine, totalLines));
        int requestedEnd = endLine > 0 ? endLine : safeStart + 20;
        int safeEnd = Math.max(safeStart, Math.min(requestedEnd, totalLines));

        StringBuilder numbered = new StringBuilder();
        for (int lineNum = safeStart; lineNum <= safeEnd; lineNum++) {
            String lineText = (lineNum - 1 < allLines.length) ? allLines[lineNum - 1] : "";
            numbered.append(String.format("%4d | %s%n", lineNum, lineText));
        }

        return new SourceCodeLinesResult(
                true,
                null,
                effectiveCommit,
                cleanPath,
                safeStart,
                safeEnd,
                totalLines,
                numbered.toString()
        );
    }

    private String resolveCommitSha(Long projectId, String commitSha) {
        if (commitSha != null && !commitSha.isBlank()) {
            return commitSha.trim();
        }
        return sourceFileRepository.findLatestCommitShaByProjectId(projectId)
                .map(String::trim)
                .orElse(null);
    }

    private String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }
}