package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Dịch vụ tìm kiếm tên hàm và đường dẫn file trên {@code code_map}.
 * Hỗ trợ chế độ DB (truy vấn SQL tham số hóa, escape LIKE) và chế độ JSON (in-memory) khi chưa có DB.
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
            @Value("${search.source:json}") String sourceMode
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

    /**
     * Tìm kiếm node theo tên hàm với thứ tự ưu tiên:
     * 1) Khớp chính xác (không phân biệt hoa thường), 2) Bắt đầu bằng, 3) Chứa.
     * Không trả trùng node; cùng mức sắp xếp theo file_path, start_line.
     */
    public List<CodeMapNode> findNodes(Long projectId, String commitSha, String name, String filePathFilter, int limit) {
        if (name == null || name.isBlank()) {
            return List.of();
        }
        int safeLimit = limit > 0 ? limit : 10;

        if ("db".equalsIgnoreCase(sourceMode) && jdbcTemplate != null) {
            return findNodesInDb(projectId, name.trim(), filePathFilter, safeLimit);
        }
        return findNodesInMemory(projectId, commitSha, name.trim(), filePathFilter, safeLimit);
    }

    /**
     * Tìm danh sách file khác nhau có đường dẫn chứa {@code pathPart}, kèm số lượng node trong từng file.
     */
    public List<FileMatch> findFiles(Long projectId, String commitSha, String pathPart, int limit) {
        if (pathPart == null || pathPart.isBlank()) {
            return List.of();
        }
        int safeLimit = limit > 0 ? limit : 10;

        if ("db".equalsIgnoreCase(sourceMode) && jdbcTemplate != null) {
            return findFilesInDb(projectId, pathPart.trim(), safeLimit);
        }
        return findFilesInMemory(projectId, commitSha, pathPart.trim(), safeLimit);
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

    private List<CodeMapNode> findNodesInMemory(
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
                        .thenComparingInt(CodeMapNode::startLine))
                .limit(limit)
                .toList();
    }

    private int matchPriority(String nodeName, String qLower) {
        if (nodeName == null) {
            return Integer.MAX_VALUE;
        }
        String lower = nodeName.toLowerCase(Locale.ROOT);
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

    private List<CodeMapNode> findNodesInDb(Long projectId, String query, String filePathFilter, int limit) {
        String escaped = escapeLike(query.toLowerCase(Locale.ROOT));
        String exact = query.toLowerCase(Locale.ROOT);
        String prefix = escaped + "%";
        String contains = "%" + escaped + "%";

        StringBuilder sql = new StringBuilder("""
                SELECT node_id, name, file_path, start_line, end_line,
                       CASE
                           WHEN LOWER(name) = :exact THEN 1
                           WHEN LOWER(name) LIKE :prefix ESCAPE '\\\\' THEN 2
                           ELSE 3
                       END AS match_rank
                FROM code_map_nodes
                WHERE project_id = :projectId
                  AND LOWER(name) LIKE :contains ESCAPE '\\\\'
                """);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("exact", exact)
                .addValue("prefix", prefix)
                .addValue("contains", contains)
                .addValue("limit", limit);

        if (filePathFilter != null && !filePathFilter.isBlank()) {
            sql.append(" AND LOWER(file_path) LIKE :fileFilter ESCAPE '\\\\'");
            params.addValue("fileFilter", "%" + escapeLike(filePathFilter.trim().toLowerCase(Locale.ROOT)) + "%");
        }

        sql.append(" ORDER BY match_rank ASC, file_path ASC, start_line ASC LIMIT :limit");

        return jdbcTemplate.query(sql.toString(), params, (rs, rowNum) -> new CodeMapNode(
                rs.getString("node_id"),
                rs.getString("name"),
                rs.getString("file_path"),
                rs.getInt("start_line"),
                rs.getInt("end_line"),
                List.of()
        ));
    }

    private List<FileMatch> findFilesInDb(Long projectId, String pathPart, int limit) {
        String escaped = "%" + escapeLike(pathPart.toLowerCase(Locale.ROOT)) + "%";
        String sql = """
                SELECT file_path, COUNT(*) AS node_count
                FROM code_map_nodes
                WHERE project_id = :projectId
                  AND LOWER(file_path) LIKE :pathPattern ESCAPE '\\\\'
                GROUP BY file_path
                ORDER BY file_path ASC
                LIMIT :limit
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("pathPattern", escaped)
                .addValue("limit", limit);

        return jdbcTemplate.query(sql, params, (rs, rowNum) -> new FileMatch(
                rs.getString("file_path"),
                rs.getLong("node_count")
        ));
    }
}
