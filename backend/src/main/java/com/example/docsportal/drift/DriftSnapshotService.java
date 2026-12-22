
package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftAlertRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.docsportal.dto.JobResult;
import java.util.List;
import java.util.HashSet;
import java.util.Objects;

@Service
public class DriftSnapshotService {

    private final JdbcTemplate jdbcTemplate;
    private final DriftAlertRepository driftAlertRepository;

    public DriftSnapshotService(
            JdbcTemplate jdbcTemplate,
            DriftAlertRepository driftAlertRepository
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.driftAlertRepository = driftAlertRepository;
    }

    public record SnapshotResult(
            int totalNodes,
            int totalMappings
    ) {}

    @Transactional
    public SnapshotResult copyUnchangedStructure(
            long projectId,
            String baseSha,
            String headSha
    ) {
        if (baseSha == null || headSha == null
                || !baseSha.matches("[0-9a-fA-F]{40}")
                || !headSha.matches("[0-9a-fA-F]{40}")
                || baseSha.equalsIgnoreCase(headSha)) {
            throw new IllegalArgumentException(
                    "Invalid commit pair"
            );
        }

        if (!driftAlertRepository.lockProjectAtBase(
                projectId, baseSha
        )) {
            throw new IllegalStateException(
                    "Project base commit has changed"
            );
        }

        int baseNodes = countNodes(projectId, baseSha);
        int baseMappings = countMappings(projectId, baseSha);

        if (baseNodes == 0 || baseMappings == 0) {
            throw new IllegalStateException(
                    "Base snapshot is missing"
            );
        }

        if (countNodes(projectId, headSha) != 0
                || countMappings(projectId, headSha) != 0) {
            throw new IllegalStateException(
                    "Head snapshot already exists"
            );
        }

        jdbcTemplate.update(
                """
                INSERT INTO code_map_node_snapshots
                (
                    project_id,
                    commit_sha,
                    node_id,
                    name,
                    file_path,
                    start_line,
                    end_line
                )
                SELECT
                    project_id,
                    ?,
                    node_id,
                    name,
                    file_path,
                    start_line,
                    end_line
                FROM code_map_node_snapshots
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                headSha,
                projectId,
                baseSha
        );

        jdbcTemplate.update(
                """
                INSERT INTO doc_source_nodes
                (
                    project_id,
                    commit_sha,
                    doc_id,
                    node_id
                )
                SELECT
                    project_id,
                    ?,
                    doc_id,
                    node_id
                FROM doc_source_nodes
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                headSha,
                projectId,
                baseSha
        );

        int headNodes = countNodes(projectId, headSha);
        int headMappings = countMappings(projectId, headSha);

        if (headNodes != baseNodes
                || headMappings != baseMappings) {
            throw new IllegalStateException(
                    "Snapshot count mismatch"
            );
        }

        return new SnapshotResult(
                headNodes,
                headMappings
        );
    }

    private int countNodes(
            long projectId,
            String commitSha
    ) {
        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM code_map_node_snapshots
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                Integer.class,
                projectId,
                commitSha
        );
    }

    private int countMappings(
            long projectId,
            String commitSha
    ) {
        return jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM doc_source_nodes
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                Integer.class,
                projectId,
                commitSha
        );
    }

public void validateUnchangedStructure(
        long projectId,
        String baseSha,
        String docId,
        List<String> changedFiles,
        JobResult result
) {
    if (result == null
            || result.codeMap() == null
            || result.documents() == null
            || changedFiles == null
            || changedFiles.isEmpty()) {
        throw new IllegalArgumentException(
                "Missing incremental analysis data"
        );
    }

    var expectedNodeIds = new HashSet<String>();

    for (String filePath : changedFiles) {

        var ids = jdbcTemplate.queryForList(
                """
                SELECT node_id
                FROM code_map_node_snapshots
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND file_path = ?
                """,
                String.class,
                projectId,
                baseSha,
                filePath
        );

        expectedNodeIds.addAll(ids);
    }

    var actualNodeIds = new HashSet<String>();

    for (var node : result.codeMap()) {

        if (!changedFiles.contains(node.filePath())
                || !actualNodeIds.add(node.nodeId())) {
            throw new IllegalStateException(
                    "Unexpected or duplicate node"
            );
        }

        var rows = jdbcTemplate.queryForList(
                """
                SELECT file_path, start_line, end_line
                FROM code_map_node_snapshots
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND node_id = ?
                """,
                projectId,
                baseSha,
                node.nodeId()
        );

        if (rows.size() != 1) {
            throw new IllegalStateException(
                    "New or missing node: " + node.nodeId()
            );
        }

        var old = rows.get(0);

        if (!Objects.equals(
                old.get("file_path"), node.filePath())
                || !Objects.equals(
                old.get("start_line"), node.startLine())
                || !Objects.equals(
                old.get("end_line"), node.endLine())) {

            throw new IllegalStateException(
                    "Node structure changed: " + node.nodeId()
            );
        }

        var oldCalls = jdbcTemplate.queryForList(
                """
                SELECT callee_node_id
                FROM node_calls
                WHERE project_id = ?
                  AND caller_node_id = ?
                """,
                String.class,
                projectId,
                node.nodeId()
        );

        if (!new HashSet<>(oldCalls).equals(
                new HashSet<>(node.calls()))) {
            throw new IllegalStateException(
                    "Node calls changed: " + node.nodeId()
            );
        }
    }

    if (!expectedNodeIds.equals(actualNodeIds)) {
        throw new IllegalStateException(
                "Changed file node coverage mismatch"
        );
    }

    var documents = result.documents().stream()
            .filter(doc -> docId.equals(doc.docId()))
            .toList();

    if (documents.size() != 1) {
        throw new IllegalStateException(
                "Expected one updated document"
        );
    }

    var oldMappings = jdbcTemplate.queryForList(
            """
            SELECT node_id
            FROM doc_source_nodes
            WHERE project_id = ?
              AND commit_sha = ?
              AND doc_id = ?
            """,
            String.class,
            projectId,
            baseSha,
            docId
    );

    if (documents.get(0).sourceNodeIds() == null
            || !new HashSet<>(oldMappings).equals(
            new HashSet<>(
                    documents.get(0).sourceNodeIds()
            ))) {
        throw new IllegalStateException(
                "Document mappings changed"
        );
        }
    }
    public void validateUpdatedDocuments(
            long projectId,
            String baseSha,
            List<String> changedFiles,
            JobResult result
    ) {

        if (result == null
                || result.documents() == null
                || changedFiles == null
                || changedFiles.isEmpty()) {
            throw new IllegalArgumentException(
                    "Missing incremental analysis data"
            );
        }

        var expectedDocIds = new HashSet<String>();

        for (String filePath : changedFiles) {

            expectedDocIds.addAll(
                    jdbcTemplate.queryForList(
                            """
                            SELECT DISTINCT d.doc_id
                            FROM doc_source_nodes d
                            JOIN code_map_node_snapshots n
                              ON n.project_id = d.project_id
                             AND n.commit_sha = d.commit_sha
                             AND n.node_id = d.node_id
                            WHERE d.project_id = ?
                              AND d.commit_sha = ?
                              AND n.file_path = ?
                              AND d.doc_id <> 'doc_overview'
                            """,
                            String.class,
                            projectId,
                            baseSha,
                            filePath
                    )
            );
        }

        var actualDocIds = new HashSet<String>();

        for (var doc : result.documents()) {

            if ("doc_overview".equals(doc.docId())) {
                continue;
            }

            if (!actualDocIds.add(doc.docId())) {
                throw new IllegalStateException(
                        "Duplicate document: " + doc.docId()
                );
            }

            validateUnchangedStructure(
                    projectId,
                    baseSha,
                    doc.docId(),
                    changedFiles,
                    result
            );
        }

        if (!expectedDocIds.equals(actualDocIds)) {
            throw new IllegalStateException(
                    "Updated document coverage mismatch"
                            + ". Expected: " + expectedDocIds
                            + ". Actual: " + actualDocIds
            );
        }
    }
}

