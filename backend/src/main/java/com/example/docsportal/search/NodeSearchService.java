package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Dịch vụ tìm kiếm tên hàm và đường dẫn file trên {@code code_map}.
 * Hỗ trợ chế độ DB (truy vấn SQL tham số hóa theo {@code project_id} và {@code commit_sha}, escape LIKE,
 * nạp {@code calls} theo lô không N+1) và chế độ JSON (in-memory) phục vụ kiểm thử.
 */
@Service
public class NodeSearchService {

    private final DocumentSource documentSource;
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final String sourceMode;

    @Autowired
    public NodeSearchService(
            DocumentSource documentSource,
            NamedParameterJdbcTemplate jdbcTemplate,
            @Value("${search.source:db}") String sourceMode
    ) {
        this.documentSource = documentSource;
        this.jdbcTemplate = jdbcTemplate;
        this.sourceMode = sourceMode;
    }

    /**
     * Constructor thuận tiện cho unit test không cần Spring context.
     */
    public NodeSearchService(DocumentSource documentSource) {
        this(documentSource, null, "json");
    }

    public record FileMatch(String filePath, long nodeCount) {
    }

    private record RankedNodeRow(
            String nodeId,
            String name,
            String filePath,
            int startLine,
            int endLine,
            int matchRank
    ) {
    }

    /**
     * Tìm kiếm node theo tên hàm (trả {@link NodeHit} kèm {@code matchType} và {@code calls}) cho {@link SearchFacade}.
     * Thứ tự ưu tiên: {@code EXACT} -> {@code PREFIX} -> {@code CONTAINS}; không trùng {@code node_id}.
     */
    public List<NodeHit> findNodeHits(
            Long projectId,
            String commitSha,
            String name,
            String filePathFilter,
            int limit
    ) {
        validateScope(projectId, commitSha);
        if (name == null || name.isBlank()) {
            return List.of();
        }
        int safeLimit = limit > 0 ? limit : 10;
        String cleanSha = commitSha.trim();
        String cleanQuery = name.trim();

        if ("db".equalsIgnoreCase(sourceMode) && jdbcTemplate != null) {
            return findNodeHitsInDb(projectId, cleanSha, cleanQuery, filePathFilter, safeLimit);
        }
        return findNodeHitsInMemory(projectId, cleanSha, cleanQuery, filePathFilter, safeLimit);
    }

    /**
     * Tìm kiếm node theo một phần đường dẫn file (trả {@link NodeHit} kèm {@code matchType} và {@code calls}).
     */
    public List<NodeHit> findNodeHitsByFile(
            Long projectId,
            String commitSha,
            String pathPart,
            int limit
    ) {
        validateScope(projectId, commitSha);
        if (pathPart == null || pathPart.isBlank()) {
            return List.of();
        }
        int safeLimit = limit > 0 ? limit : 10;
        String cleanSha = commitSha.trim();
        String cleanPath = pathPart.trim();

        if ("db".equalsIgnoreCase(sourceMode) && jdbcTemplate != null) {
            return findNodeHitsByFileInDb(projectId, cleanSha, cleanPath, safeLimit);
        }
        return findNodeHitsByFileInMemory(projectId, cleanSha, cleanPath, safeLimit);
    }

    /**
     * Tìm kiếm node theo tên hàm (giữ tương thích ngược cho code và test cũ).
     */
    public List<CodeMapNode> findNodes(Long projectId, String commitSha, String name, String filePathFilter, int limit) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        List<NodeHit> hits = findNodeHits(projectId, commitSha, name, filePathFilter, limit);
        return hits.stream()
                .map(h -> new CodeMapNode(
                        h.node().nodeId(),
                        h.node().name(),
                        h.node().filePath(),
                        h.node().startLine(),
                        h.node().endLine(),
                        h.calls().stream().map(CallRef::calleeNodeId).toList()
                ))
                .toList();
    }

    /**
     * Tìm danh sách file khác nhau có đường dẫn chứa {@code pathPart}, kèm số lượng node trong từng file.
     */
    public List<FileMatch> findFiles(Long projectId, String commitSha, String pathPart, int limit) {
        if (pathPart == null || pathPart.isBlank()) {
            return List.of();
        }
        validateScope(projectId, commitSha);
        int safeLimit = limit > 0 ? limit : 10;

        if ("db".equalsIgnoreCase(sourceMode) && jdbcTemplate != null) {
            return findFilesInDb(projectId, commitSha.trim(), pathPart.trim(), safeLimit);
        }
        return findFilesInMemory(projectId, commitSha.trim(), pathPart.trim(), safeLimit);
    }

    /**
     * Thoát ký tự đặc biệt của toán tử LIKE trong SQL: {@code \}, {@code %}, {@code _}.
     */
    public static String escapeLike(String input) {
        if (input == null) {
            return "";
        }
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private List<NodeHit> findNodeHitsInMemory(
            Long projectId,
            String commitSha,
            String query,
            String filePathFilter,
            int limit
    ) {
        String qLower = query.toLowerCase(Locale.ROOT);
        String filterLower = filePathFilter != null && !filePathFilter.isBlank()
                ? filePathFilter.trim().toLowerCase(Locale.ROOT)
                : null;

        List<CodeMapNode> nodes = documentSource.loadNodes(projectId, commitSha);
        Map<String, List<CallRef>> callMap = documentSource.loadNodeCalls(projectId, commitSha);

        Map<String, CodeMapNode> deduplicated = new LinkedHashMap<>();
        for (CodeMapNode node : nodes) {
            if (node != null && node.nodeId() != null) {
                deduplicated.putIfAbsent(node.nodeId(), node);
            }
        }

        return deduplicated.values().stream()
                .filter(n -> filterLower == null || (n.filePath() != null && n.filePath().toLowerCase(Locale.ROOT).contains(filterLower)))
                .filter(n -> matchPriority(n.name(), qLower) <= 3)
                .sorted(Comparator
                        .comparingInt((CodeMapNode n) -> matchPriority(n.name(), qLower))
                        .thenComparing(n -> n.filePath() != null ? n.filePath() : "")
                        .thenComparingInt(n -> n.startLine() != null ? n.startLine() : 0)
                        .thenComparing(CodeMapNode::nodeId))
                .limit(limit)
                .map(n -> toNodeHit(n, rankToMatchType(matchPriority(n.name(), qLower)), callMap.getOrDefault(n.nodeId(), List.of())))
                .toList();
    }

    private List<NodeHit> findNodeHitsByFileInMemory(
            Long projectId,
            String commitSha,
            String pathPart,
            int limit
    ) {
        String qLower = pathPart.toLowerCase(Locale.ROOT);
        List<CodeMapNode> nodes = documentSource.loadNodes(projectId, commitSha);
        Map<String, List<CallRef>> callMap = documentSource.loadNodeCalls(projectId, commitSha);

        Map<String, CodeMapNode> deduplicated = new LinkedHashMap<>();
        for (CodeMapNode node : nodes) {
            if (node != null && node.nodeId() != null) {
                deduplicated.putIfAbsent(node.nodeId(), node);
            }
        }

        return deduplicated.values().stream()
                .filter(n -> matchPriority(n.filePath(), qLower) <= 3)
                .sorted(Comparator
                        .comparingInt((CodeMapNode n) -> matchPriority(n.filePath(), qLower))
                        .thenComparing(n -> n.filePath() != null ? n.filePath() : "")
                        .thenComparingInt(n -> n.startLine() != null ? n.startLine() : 0)
                        .thenComparing(CodeMapNode::nodeId))
                .limit(limit)
                .map(n -> toNodeHit(n, rankToMatchType(matchPriority(n.filePath(), qLower)), callMap.getOrDefault(n.nodeId(), List.of())))
                .toList();
    }

    private List<NodeHit> findNodeHitsInDb(
            Long projectId,
            String commitSha,
            String query,
            String filePathFilter,
            int limit
    ) {
        String exact = query.toLowerCase(Locale.ROOT);
        String escaped = escapeLike(exact);
        String prefix = escaped + "%";
        String contains = "%" + escaped + "%";

        StringBuilder sql = new StringBuilder("""
                SELECT n.node_id, n.name, n.file_path, n.start_line, n.end_line,
                       CASE
                           WHEN LOWER(n.name) = :exact THEN 1
                           WHEN LOWER(n.name) LIKE :prefix ESCAPE :escapeChar THEN 2
                           ELSE 3
                       END AS match_rank
                FROM code_map_nodes n
                JOIN projects p ON p.id = n.project_id
                WHERE n.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                  AND LOWER(n.name) LIKE :contains ESCAPE :escapeChar
                """);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", commitSha)
                .addValue("exact", exact)
                .addValue("prefix", prefix)
                .addValue("contains", contains)
                .addValue("escapeChar", "\\")
                .addValue("limit", limit);

        if (filePathFilter != null && !filePathFilter.isBlank()) {
            sql.append(" AND LOWER(n.file_path) LIKE :fileFilter ESCAPE :escapeChar");
            params.addValue("fileFilter", "%" + escapeLike(filePathFilter.trim().toLowerCase(Locale.ROOT)) + "%");
        }

        sql.append(" ORDER BY match_rank ASC, n.file_path ASC, n.start_line ASC, n.node_id ASC LIMIT :limit");

        List<RankedNodeRow> rows = jdbcTemplate.query(sql.toString(), params, (rs, rowNum) -> new RankedNodeRow(
                rs.getString("node_id"),
                rs.getString("name"),
                rs.getString("file_path"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getInt("match_rank")
        ));

        return attachCallsFromDb(projectId, commitSha, rows);
    }

    private List<NodeHit> findNodeHitsByFileInDb(
            Long projectId,
            String commitSha,
            String pathPart,
            int limit
    ) {
        String exact = pathPart.toLowerCase(Locale.ROOT);
        String escaped = escapeLike(exact);
        String prefix = escaped + "%";
        String contains = "%" + escaped + "%";

        String sql = """
                SELECT n.node_id, n.name, n.file_path, n.start_line, n.end_line,
                       CASE
                           WHEN LOWER(n.file_path) = :exact THEN 1
                           WHEN LOWER(n.file_path) LIKE :prefix ESCAPE :escapeChar THEN 2
                           ELSE 3
                       END AS match_rank
                FROM code_map_nodes n
                JOIN projects p ON p.id = n.project_id
                WHERE n.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                  AND LOWER(n.file_path) LIKE :contains ESCAPE :escapeChar
                ORDER BY match_rank ASC, n.file_path ASC, n.start_line ASC, n.node_id ASC
                LIMIT :limit
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", commitSha)
                .addValue("exact", exact)
                .addValue("prefix", prefix)
                .addValue("contains", contains)
                .addValue("escapeChar", "\\")
                .addValue("limit", limit);

        List<RankedNodeRow> rows = jdbcTemplate.query(sql, params, (rs, rowNum) -> new RankedNodeRow(
                rs.getString("node_id"),
                rs.getString("name"),
                rs.getString("file_path"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                rs.getInt("match_rank")
        ));

        return attachCallsFromDb(projectId, commitSha, rows);
    }

    private List<NodeHit> attachCallsFromDb(Long projectId, String commitSha, List<RankedNodeRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> callerNodeIds = rows.stream().map(RankedNodeRow::nodeId).distinct().toList();

        String callSql = """
                SELECT nc.caller_node_id, nc.callee_node_id, nc.callee_pk,
                       callee.name AS callee_name
                FROM node_calls nc
                JOIN projects p ON p.id = nc.project_id
                LEFT JOIN code_map_nodes callee ON callee.id = nc.callee_pk
                WHERE nc.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                  AND nc.caller_node_id IN (:callerNodeIds)
                ORDER BY nc.id ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", commitSha)
                .addValue("callerNodeIds", callerNodeIds);

        Map<String, List<CallRef>> callsByCaller = new LinkedHashMap<>();
        jdbcTemplate.query(callSql, params, rs -> {
            String callerId = rs.getString("caller_node_id");
            String calleeId = rs.getString("callee_node_id");
            if (callerId == null || calleeId == null || calleeId.isBlank()) {
                return;
            }
            rs.getLong("callee_pk");
            boolean resolved = !rs.wasNull();
            String calleeName = resolved ? rs.getString("callee_name") : null;
            callsByCaller.computeIfAbsent(callerId, k -> new ArrayList<>())
                    .add(new CallRef(calleeId, calleeName, resolved));
        });

        List<NodeHit> result = new ArrayList<>(rows.size());
        for (RankedNodeRow r : rows) {
            NodeRef ref = new NodeRef(r.nodeId(), r.name(), r.filePath(), r.startLine(), r.endLine(), true);
            List<CallRef> calls = callsByCaller.getOrDefault(r.nodeId(), List.of());
            result.add(new NodeHit(ref, rankToMatchType(r.matchRank()), calls));
        }
        return result;
    }

    private List<FileMatch> findFilesInMemory(Long projectId, String commitSha, String pathPart, int limit) {
        String qLower = pathPart.toLowerCase(Locale.ROOT);
        List<CodeMapNode> nodes = documentSource.loadNodes(projectId, commitSha);

        Map<String, Long> grouped = nodes.stream()
                .filter(n -> n.filePath() != null && n.filePath().toLowerCase(Locale.ROOT).contains(qLower))
                .collect(Collectors.groupingBy(CodeMapNode::filePath, LinkedHashMap::new, Collectors.counting()));

        return grouped.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .limit(limit)
                .map(e -> new FileMatch(e.getKey(), e.getValue()))
                .toList();
    }

    private List<FileMatch> findFilesInDb(Long projectId, String commitSha, String pathPart, int limit) {
        String escaped = "%" + escapeLike(pathPart.toLowerCase(Locale.ROOT)) + "%";
        String sql = """
                SELECT n.file_path, COUNT(*) AS node_count
                FROM code_map_nodes n
                JOIN projects p ON p.id = n.project_id
                WHERE n.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                  AND LOWER(n.file_path) LIKE :pathPattern ESCAPE :escapeChar
                GROUP BY n.file_path
                ORDER BY n.file_path ASC
                LIMIT :limit
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", commitSha)
                .addValue("pathPattern", escaped)
                .addValue("escapeChar", "\\")
                .addValue("limit", limit);

        return jdbcTemplate.query(sql, params, (rs, rowNum) -> new FileMatch(
                rs.getString("file_path"),
                rs.getLong("node_count")
        ));
    }

    private NodeHit toNodeHit(CodeMapNode node, String matchType, List<CallRef> calls) {
        int start = node.startLine() != null ? node.startLine() : 0;
        int end = node.endLine() != null ? node.endLine() : 0;
        NodeRef ref = new NodeRef(node.nodeId(), node.name(), node.filePath(), start, end, true);
        return new NodeHit(ref, matchType, calls);
    }

    private int matchPriority(String candidate, String qLower) {
        if (candidate == null) {
            return Integer.MAX_VALUE;
        }
        String lower = candidate.toLowerCase(Locale.ROOT);
        if (lower.equals(qLower)) {
            return 1;
        }
        if (lower.startsWith(qLower)) {
            return 2;
        }
        if (lower.contains(qLower)) {
            return 3;
        }
        return Integer.MAX_VALUE;
    }

    private String rankToMatchType(int rank) {
        return switch (rank) {
            case 1 -> "EXACT";
            case 2 -> "PREFIX";
            default -> "CONTAINS";
        };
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
