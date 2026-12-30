package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.search.DocSearchService;
import com.example.docsportal.search.DocumentSource;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(ChatToolsService.class);
    public static final int DEFAULT_CALL_DEPTH = 1;
    public static final String VECTOR_DB_UNAVAILABLE_MSG =
            "Không thể truy vấn Vector DB lúc này, hãy tiếp tục dựa trên thông tin khác đã tìm được.";
    public static final String SOURCE_CODE_UNAVAILABLE_MSG =
            "Không thể đọc mã nguồn gốc lúc này, hãy tiếp tục dựa trên thông tin khác đã tìm được.";
    public static final String LINKED_FILES_UNAVAILABLE_MSG =
            "Không thể tra cứu danh sách file liên kết lúc này, hãy tiếp tục dựa trên thông tin khác đã tìm được.";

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

        String effectiveCommit;
        try {
            effectiveCommit = resolveCommitSha(projectId, commitSha);
        } catch (RuntimeException e) {
            log.warn("Lỗi xác định commit_sha khi đọc code gốc (projectId={}): {}", projectId, e.getMessage());
            return new SourceCodeLinesResult(false, SOURCE_CODE_UNAVAILABLE_MSG, null, cleanPath, startLine, endLine, 0, "");
        }
        if (effectiveCommit == null || effectiveCommit.isBlank()) {
            return new SourceCodeLinesResult(false, "Không xác định được commit_sha cho projectId=" + projectId, null, cleanPath, startLine, endLine, 0, "");
        }

        java.util.Optional<SourceFileRepository.StoredSourceFile> storedOpt;
        try {
            storedOpt = sourceFileRepository.findFileContent(projectId, effectiveCommit, cleanPath);
        } catch (RuntimeException e) {
            log.warn("Lỗi đọc source_files (projectId={}, file={}): {}", projectId, cleanPath, e.getMessage());
            return new SourceCodeLinesResult(false, SOURCE_CODE_UNAVAILABLE_MSG, effectiveCommit, cleanPath, startLine, endLine, 0, "");
        }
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

    // ====================== Chat V2: nâng cấp công cụ ======================

    public static final String TOOL_SEARCH = "tim_trong_tai_lieu";
    public static final String TOOL_LINKED = "xem_file_lien_ket";
    public static final String TOOL_READ = "doc_lai_dong_code_goc";
    public static final int MAX_LINK_DEPTH = 3;
    private static final int MAX_LINKED_ROWS = 40;
    private static final java.util.regex.Pattern TOKEN = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_./-]{2,}");
    private static final java.util.regex.Pattern IMPORT_LINE = java.util.regex.Pattern.compile(
            "^\\s*(import\\s.+|.*\\brequire\\s*\\(.+|from\\s+\\S+\\s+import\\s.+|#include\\s.+|using\\s+[\\w.]+;)");

    public record CodeSearchHit(String filePath, int line, String snippet) {}

    public record CombinedSearchResult(
            List<DocSearchService.DocSearchResult> docs,
            List<CodeMapNode> nodes,
            List<CodeSearchHit> codeHits,
            List<String> warnings
    ) {
        public CombinedSearchResult(
                List<DocSearchService.DocSearchResult> docs,
                List<CodeMapNode> nodes,
                List<CodeSearchHit> codeHits
        ) {
            this(docs, nodes, codeHits, List.of());
        }
    }

    /**
     * Công cụ 1 (nâng cấp): tìm trong tài liệu (vector search) VÀ mã nguồn (tên node, đường dẫn, nội dung source_files).
     * Mỗi nguồn dữ liệu được bọc try/catch riêng để một nguồn lỗi không làm hỏng phần thông tin còn lại.
     */
    public CombinedSearchResult timTrongTaiLieuVaMaNguon(Long projectId, String commitSha, String query) {
        List<String> warnings = new ArrayList<>();
        String commit = null;
        try {
            commit = resolveCommitSha(projectId, commitSha);
        } catch (RuntimeException e) {
            log.warn("Lỗi xác định commit_sha trong timTrongTaiLieuVaMaNguon: {}", e.getMessage());
            warnings.add(SOURCE_CODE_UNAVAILABLE_MSG);
        }

        List<DocSearchService.DocSearchResult> docs = List.of();
        try {
            if (docSearchService != null) {
                docs = timTrongTaiLieu(projectId, commit, query);
            }
        } catch (RuntimeException e) {
            log.warn("Lỗi truy vấn Vector DB trong tim_trong_tai_lieu: {}", e.getMessage());
            docs = List.of();
            warnings.add(VECTOR_DB_UNAVAILABLE_MSG);
        }

        List<String> tokens = new ArrayList<>();
        java.util.regex.Matcher m = TOKEN.matcher(query == null ? "" : query);
        while (m.find() && tokens.size() < 5) {
            tokens.add(m.group());
        }

        List<CodeMapNode> nodes = new ArrayList<>();
        if (documentSource != null && commit != null) {
            try {
                for (CodeMapNode n : documentSource.loadNodes(projectId, commit)) {
                    if (n == null || n.name() == null) continue;
                    String hay = (n.name() + " " + (n.filePath() == null ? "" : n.filePath())).toLowerCase();
                    if (tokens.stream().anyMatch(t -> hay.contains(t.toLowerCase()))) {
                        nodes.add(n);
                        if (nodes.size() >= 10) break;
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Lỗi đọc code_map trong tim_trong_tai_lieu: {}", e.getMessage());
                warnings.add(LINKED_FILES_UNAVAILABLE_MSG);
            }
        }

        List<CodeSearchHit> hits = new ArrayList<>();
        if (sourceFileRepository != null && commit != null) {
            try {
                for (String token : tokens) {
                    if (hits.size() >= 10) break;
                    var files = sourceFileRepository.searchContent(projectId, commit, token, 5);
                    for (var f : files) {
                        String[] lines = (f.content() == null ? "" : f.content()).replace("\r\n", "\n").split("\n", -1);
                        for (int i = 0; i < lines.length; i++) {
                            if (lines[i].toLowerCase().contains(token.toLowerCase())) {
                                hits.add(new CodeSearchHit(f.filePath(), i + 1, lines[i].trim()));
                                break;
                            }
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Lỗi tìm kiếm trong source_files: {}", e.getMessage());
                warnings.add(SOURCE_CODE_UNAVAILABLE_MSG);
            }
        }
        return new CombinedSearchResult(docs, nodes, hits, List.copyOf(warnings));
    }

    /**
     * Công cụ 2 (nâng cấp): truy vết luồng gọi hàm (calls), callers (references) và imports của file/hàm,
     * đi tối đa {@link #MAX_LINK_DEPTH} bước để chạm 2–3 file liên quan.
     * {@code target} có thể là node_id, tên hàm hoặc đường dẫn file.
     */
    public String xemFileLienKetTheoMucTieu(Long projectId, String commitSha, String target, int depth) {
        if (target == null || target.isBlank()) {
            return "LỖI: cần truyền node_id, name hoặc file_path";
        }
        String commit;
        List<CodeMapNode> all;
        try {
            commit = resolveCommitSha(projectId, commitSha);
            all = documentSource == null ? List.of() : documentSource.loadNodes(projectId, commit);
        } catch (RuntimeException e) {
            log.warn("Lỗi tải code_map trong xem_file_lien_ket: {}", e.getMessage());
            return LINKED_FILES_UNAVAILABLE_MSG;
        }
        int safeDepth = Math.max(1, Math.min(depth <= 0 ? 2 : depth, MAX_LINK_DEPTH));
        Map<String, CodeMapNode> index = new LinkedHashMap<>();
        for (CodeMapNode n : all) {
            if (n != null && n.nodeId() != null) index.putIfAbsent(n.nodeId(), n);
        }
        String t = target.trim().replace('\\', '/');
        List<CodeMapNode> roots = new ArrayList<>();
        CodeMapNode byId = index.get(t);
        if (byId != null) {
            roots.add(byId);
        } else {
            for (CodeMapNode n : index.values()) {
                String fp = n.filePath() == null ? "" : n.filePath().replace('\\', '/');
                if (fp.equalsIgnoreCase(t) || fp.endsWith("/" + t) || (n.name() != null && n.name().equalsIgnoreCase(t))) {
                    roots.add(n);
                }
            }
            if (roots.isEmpty()) {
                for (CodeMapNode n : index.values()) {
                    if (n.name() != null && n.name().toLowerCase().contains(t.toLowerCase())) roots.add(n);
                }
            }
        }
        if (roots.isEmpty()) {
            return "Không tìm thấy node/file khớp với '" + target + "' trong code_map.";
        }
        if (roots.size() > 5) roots = roots.subList(0, 5);

        StringBuilder sb = new StringBuilder();
        Set<String> files = new java.util.LinkedHashSet<>();
        for (CodeMapNode root : roots) {
            sb.append("GỐC: ").append(describe(root)).append('\n');
            if (root.filePath() != null) files.add(root.filePath());
            Set<String> visited = new HashSet<>();
            visited.add(root.nodeId());
            Queue<Object[]> queue = new ArrayDeque<>();
            queue.add(new Object[]{root, 0});
            int rows = 0;
            while (!queue.isEmpty() && rows < MAX_LINKED_ROWS) {
                Object[] cur = queue.poll();
                CodeMapNode node = (CodeMapNode) cur[0];
                int d = (Integer) cur[1];
                if (d >= safeDepth) continue;
                for (String calleeId : node.calls()) {
                    CodeMapNode callee = calleeId == null ? null : index.get(calleeId);
                    rows++;
                    if (callee == null) {
                        sb.append("  ".repeat(d + 1)).append("calls -> ").append(calleeId).append(" (chưa phân tích)\n");
                        continue;
                    }
                    sb.append("  ".repeat(d + 1)).append("calls -> ").append(describe(callee)).append('\n');
                    if (callee.filePath() != null) files.add(callee.filePath());
                    if (visited.add(callee.nodeId())) queue.add(new Object[]{callee, d + 1});
                }
            }
            for (CodeMapNode other : index.values()) {
                if (!other.nodeId().equals(root.nodeId()) && other.calls().contains(root.nodeId())) {
                    sb.append("  references <- ").append(describe(other)).append('\n');
                    if (other.filePath() != null) files.add(other.filePath());
                }
            }
        }
        // imports của các file gốc
        if (sourceFileRepository != null && commit != null) {
            try {
                for (CodeMapNode root : roots) {
                    if (root.filePath() == null) continue;
                    var stored = sourceFileRepository.findFileContent(projectId, commit, root.filePath());
                    if (stored.isEmpty()) continue;
                    String[] lines = (stored.get().content() == null ? "" : stored.get().content()).replace("\r\n", "\n").split("\n", -1);
                    for (int i = 0; i < lines.length && i < 400; i++) {
                        if (IMPORT_LINE.matcher(lines[i]).find()) {
                            sb.append("  imports ").append(root.filePath()).append(':').append(i + 1).append(" | ").append(lines[i].trim()).append('\n');
                        }
                    }
                }
            } catch (RuntimeException e) {
                log.warn("Lỗi đọc imports từ source_files trong xem_file_lien_ket: {}", e.getMessage());
                sb.append("  [LƯU Ý] ").append(SOURCE_CODE_UNAVAILABLE_MSG).append('\n');
            }
        }
        sb.append("CÁC FILE LIÊN QUAN: ").append(String.join(", ", files)).append('\n');
        return sb.toString();
    }

    private static String describe(CodeMapNode n) {
        return n.name() + " (node_id=" + n.nodeId() + ") [" + n.filePath() + ":" + n.startLine() + "-" + n.endLine() + "]";
    }

    /**
     * Điều phối một lệnh gọi tool của LLM ({@code {"tool":..., "args":{...}}}) và trả về văn bản kết quả.
     * Bọc try/catch riêng cho từng công cụ để lỗi giữa chừng (Vector DB, đọc code gốc) không làm sập cả câu trả lời.
     */
    public String chayCongCu(Long projectId, String commitSha, String tool, JsonNode args) {
        JsonNode a = args == null ? com.fasterxml.jackson.databind.node.MissingNode.getInstance() : args;
        if (TOOL_SEARCH.equals(tool)) {
            try {
                String q = firstText(a, "query", "cau_hoi", "question");
                CombinedSearchResult r = timTrongTaiLieuVaMaNguon(projectId, commitSha, q);
                StringBuilder sb = new StringBuilder();
                if (!r.warnings().isEmpty()) {
                    for (String w : r.warnings()) {
                        sb.append("[LƯU Ý] ").append(w).append('\n');
                    }
                }
                sb.append("TÀI LIỆU:\n");
                if (r.docs().isEmpty()) sb.append("  (không có)\n");
                for (var d : r.docs()) {
                    String text = d.text() == null ? "" : d.text();
                    sb.append("  - ").append(d.docTitle()).append(" | ").append(d.specKey()).append(": ")
                            .append(text.length() > 400 ? text.substring(0, 400) + "..." : text).append('\n');
                    if (d.nodes() != null) {
                        for (var n : d.nodes()) {
                            sb.append("      node ").append(n.name()).append(" [").append(n.filePath()).append(':')
                                    .append(n.startLine()).append('-').append(n.endLine()).append("]\n");
                        }
                    }
                }
                sb.append("NODE MÃ NGUỒN:\n");
                if (r.nodes().isEmpty()) sb.append("  (không có)\n");
                for (CodeMapNode n : r.nodes()) sb.append("  - ").append(describe(n)).append('\n');
                sb.append("KHỚP TRONG NỘI DUNG FILE:\n");
                if (r.codeHits().isEmpty()) sb.append("  (không có)\n");
                for (CodeSearchHit h : r.codeHits()) {
                    sb.append("  - ").append(h.filePath()).append(':').append(h.line()).append(" | ").append(h.snippet()).append('\n');
                }
                return sb.toString();
            } catch (RuntimeException e) {
                log.warn("Lỗi công cụ {}: {}", TOOL_SEARCH, e.getMessage());
                return VECTOR_DB_UNAVAILABLE_MSG;
            }
        }
        if (TOOL_LINKED.equals(tool)) {
            try {
                String target = firstText(a, "node_id", "file_path", "name", "target");
                int depth = a.path("depth").asInt(2);
                return xemFileLienKetTheoMucTieu(projectId, commitSha, target, depth);
            } catch (RuntimeException e) {
                log.warn("Lỗi công cụ {}: {}", TOOL_LINKED, e.getMessage());
                return LINKED_FILES_UNAVAILABLE_MSG;
            }
        }
        if (TOOL_READ.equals(tool)) {
            try {
                String fp = firstText(a, "file_path", "path");
                int start = a.path("start_line").asInt(1);
                int end = a.path("end_line").asInt(0);
                SourceCodeLinesResult r = docLaiDongCodeGoc(projectId, commitSha, fp, start, end);
                if (!r.found()) return "LỖI: " + r.error();
                return "FILE " + r.filePath() + " (tổng " + r.totalLines() + " dòng), dòng " + r.startLine() + "-" + r.endLine() + ":\n" + r.numberedCode();
            } catch (RuntimeException e) {
                log.warn("Lỗi công cụ {}: {}", TOOL_READ, e.getMessage());
                return SOURCE_CODE_UNAVAILABLE_MSG;
            }
        }
        return "LỖI: công cụ không tồn tại: " + tool + ". Chỉ có: " + TOOL_SEARCH + ", " + TOOL_LINKED + ", " + TOOL_READ;
    }

    private static String firstText(JsonNode node, String... keys) {
        for (String k : keys) {
            String v = node.path(k).asText("");
            if (!v.isBlank()) return v;
        }
        return "";
    }

    private String resolveCommitSha(Long projectId, String commitSha) {
        if (commitSha != null && !commitSha.isBlank()) {
            return commitSha.trim();
        }
        if (sourceFileRepository == null || projectId == null) {
            return null;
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