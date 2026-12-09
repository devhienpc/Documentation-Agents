package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Bản cài đặt {@link DocumentSource} đọc dữ liệu thật từ MySQL theo schema Flyway hiện có:
 * <ul>
 *     <li>{@code projects} (lọc {@code id = project_id} và {@code latest_commit_sha = commit_sha})</li>
 *     <li>{@code documents} (cột {@code source_node_ids} kiểu JSON thay cho bảng riêng {@code doc_source_nodes})</li>
 *     <li>{@code doc_specs} (cột {@code document_id}, thứ tự {@code id ASC} bảo toàn đúng thứ tự nạp ban đầu)</li>
 *     <li>{@code code_map_nodes} và {@code node_calls} (giữ cả lời gọi có {@code callee_pk IS NULL} với {@code resolved = false})</li>
 * </ul>
 * Nạp toàn bộ theo lô (batch query), tuyệt đối không truy vấn N+1.
 */
@Component
@ConditionalOnProperty(name = "search.source", havingValue = "db", matchIfMissing = true)
public class DbDocumentSource implements DocumentSource {

    private static final Logger log = LoggerFactory.getLogger(DbDocumentSource.class);

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public DbDocumentSource(NamedParameterJdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    private record RawDocRow(
            long id,
            String docId,
            String title,
            String path,
            String markdown,
            String mermaidDiagram,
            String sourceNodeIdsJson
    ) {
    }

    private record RawNodeRow(
            long id,
            String nodeId,
            String name,
            String filePath,
            int startLine,
            int endLine
    ) {
    }

    @Override
    public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
        validateScope(projectId, commitSha);

        String docSql = """
                SELECT d.id, d.doc_id, d.title, d.path, d.markdown, d.mermaid_diagram, d.source_node_ids
                FROM documents d
                JOIN projects p ON p.id = d.project_id
                WHERE d.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                ORDER BY d.id ASC
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", commitSha.trim());

        List<RawDocRow> docRows = jdbcTemplate.query(docSql, params, (rs, rowNum) -> new RawDocRow(
                rs.getLong("id"),
                rs.getString("doc_id"),
                rs.getString("title"),
                rs.getString("path"),
                rs.getString("markdown"),
                rs.getString("mermaid_diagram"),
                rs.getString("source_node_ids")
        ));

        if (docRows.isEmpty()) {
            return List.of();
        }

        List<Long> docPks = docRows.stream().map(RawDocRow::id).toList();
        Map<Long, List<SpecItem>> specsByDocPk = new LinkedHashMap<>();

        String specSql = """
                SELECT ds.document_id, ds.spec_key, ds.spec_value
                FROM doc_specs ds
                WHERE ds.document_id IN (:docPks)
                ORDER BY ds.document_id ASC, ds.id ASC
                """;
        jdbcTemplate.query(
                specSql,
                new MapSqlParameterSource("docPks", docPks),
                rs -> {
                    long docPk = rs.getLong("document_id");
                    String key = rs.getString("spec_key");
                    String val = rs.getString("spec_value");
                    specsByDocPk.computeIfAbsent(docPk, k -> new ArrayList<>())
                            .add(new SpecItem(key, val != null ? val : ""));
                }
        );

        List<DocumentDto> result = new ArrayList<>(docRows.size());
        for (RawDocRow row : docRows) {
            List<String> sourceNodeIds = parseSourceNodeIds(row.docId(), row.sourceNodeIdsJson());
            List<SpecItem> specs = specsByDocPk.getOrDefault(row.id(), List.of());
            result.add(new DocumentDto(
                    row.docId(),
                    row.title(),
                    row.path(),
                    row.markdown(),
                    row.mermaidDiagram(),
                    sourceNodeIds,
                    specs
            ));
        }
        return result;
    }

    @Override
    public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
        validateScope(projectId, commitSha);
        List<RawNodeRow> nodeRows = queryNodeRows(projectId, commitSha.trim());
        if (nodeRows.isEmpty()) {
            return List.of();
        }

        Map<Long, String> pkToNodeId = new LinkedHashMap<>(nodeRows.size());
        for (RawNodeRow row : nodeRows) {
            pkToNodeId.put(row.id(), row.nodeId());
        }

        Map<String, List<CallRef>> callsByCaller = queryCallRefsByCaller(projectId, commitSha.trim(), pkToNodeId);

        List<CodeMapNode> nodes = new ArrayList<>(nodeRows.size());
        for (RawNodeRow row : nodeRows) {
            List<String> calleeIds = callsByCaller.getOrDefault(row.nodeId(), List.of()).stream()
                    .map(CallRef::calleeNodeId)
                    .toList();
            nodes.add(new CodeMapNode(
                    row.nodeId(),
                    row.name(),
                    row.filePath(),
                    row.startLine(),
                    row.endLine(),
                    calleeIds
            ));
        }
        return nodes;
    }

    @Override
    public Map<String, List<CallRef>> loadNodeCalls(Long projectId, String commitSha) {
        validateScope(projectId, commitSha);
        List<RawNodeRow> nodeRows = queryNodeRows(projectId, commitSha.trim());
        if (nodeRows.isEmpty()) {
            return Map.of();
        }

        Map<Long, String> pkToNodeId = new LinkedHashMap<>(nodeRows.size());
        Map<String, List<CallRef>> initialized = new LinkedHashMap<>(nodeRows.size());
        for (RawNodeRow row : nodeRows) {
            pkToNodeId.put(row.id(), row.nodeId());
            initialized.put(row.nodeId(), List.of());
        }

        Map<String, List<CallRef>> loaded = queryCallRefsByCaller(projectId, commitSha.trim(), pkToNodeId);
        for (Map.Entry<String, List<CallRef>> entry : loaded.entrySet()) {
            initialized.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return initialized;
    }

    @Override
    public Optional<String> resolveLatestCommitSha(Long projectId) {
        if (projectId == null) {
            return Optional.empty();
        }
        String sql = "SELECT latest_commit_sha FROM projects WHERE id = :projectId";
        List<String> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("projectId", projectId),
                (rs, rowNum) -> rs.getString("latest_commit_sha")
        );
        return rows.stream()
                .filter(s -> s != null && !s.isBlank())
                .map(String::trim)
                .findFirst();
    }

    private List<RawNodeRow> queryNodeRows(Long projectId, String trimmedCommitSha) {
        String nodeSql = """
                SELECT n.id, n.node_id, n.name, n.file_path, n.start_line, n.end_line
                FROM code_map_nodes n
                JOIN projects p ON p.id = n.project_id
                WHERE n.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                ORDER BY n.id ASC
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", trimmedCommitSha);

        return jdbcTemplate.query(nodeSql, params, (rs, rowNum) -> new RawNodeRow(
                rs.getLong("id"),
                rs.getString("node_id"),
                rs.getString("name"),
                rs.getString("file_path"),
                rs.getInt("start_line"),
                rs.getInt("end_line")
        ));
    }

    private Map<String, List<CallRef>> queryCallRefsByCaller(
            Long projectId,
            String trimmedCommitSha,
            Map<Long, String> pkToNodeId
    ) {
        String callSql = """
                SELECT nc.caller_pk, nc.caller_node_id, nc.callee_node_id, nc.callee_pk,
                       callee.name AS callee_name
                FROM node_calls nc
                JOIN projects p ON p.id = nc.project_id
                LEFT JOIN code_map_nodes callee ON callee.id = nc.callee_pk
                WHERE nc.project_id = :projectId
                  AND p.latest_commit_sha = :commitSha
                ORDER BY nc.id ASC
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("projectId", projectId)
                .addValue("commitSha", trimmedCommitSha);

        Map<String, List<CallRef>> callsByCaller = new LinkedHashMap<>();
        jdbcTemplate.query(callSql, params, rs -> {
            long callerPkVal = rs.getLong("caller_pk");
            Long callerPk = rs.wasNull() ? null : callerPkVal;
            String callerNodeId = rs.getString("caller_node_id");
            if ((callerNodeId == null || callerNodeId.isBlank()) && callerPk != null) {
                callerNodeId = pkToNodeId.get(callerPk);
            }
            String calleeNodeId = rs.getString("callee_node_id");
            if (callerNodeId == null || callerNodeId.isBlank() || calleeNodeId == null || calleeNodeId.isBlank()) {
                return;
            }

            rs.getLong("callee_pk");
            boolean hasCalleePk = !rs.wasNull();
            String calleeName = hasCalleePk ? rs.getString("callee_name") : null;
            boolean resolved = hasCalleePk;

            callsByCaller.computeIfAbsent(callerNodeId, k -> new ArrayList<>())
                    .add(new CallRef(calleeNodeId, calleeName, resolved));
        });
        return callsByCaller;
    }

    private List<String> parseSourceNodeIds(String docId, String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            // Xử lý tương thích khi H2 chế độ MySQL bọc cột JSON dưới dạng chuỗi JSON
            if (node != null && node.isTextual()) {
                node = objectMapper.readTree(node.asText());
            }
            if (node == null || !node.isArray()) {
                return List.of();
            }
            List<String> ids = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                if (item != null && !item.isNull()) {
                    String text = item.asText();
                    if (!text.isBlank()) {
                        ids.add(text);
                    }
                }
            }
            return ids;
        } catch (Exception ex) {
            log.warn("Không thể đọc JSON source_node_ids của tài liệu '{}': {}", docId, ex.getMessage());
            return List.of();
        }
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
