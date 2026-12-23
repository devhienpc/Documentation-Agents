
package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
public class DriftRefreshService {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DriftAlertRepository alertRepository;
    private final DriftUpdateService updateService;
    private final DriftSourceSyncService sourceService;
    private final DriftSnapshotService snapshotService;
    private final DriftIncrementalIngestionService ingestionService;
    private final IndexingService indexingService;

    public DriftRefreshService(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            DriftAlertRepository alertRepository,
            DriftUpdateService updateService,
            DriftSourceSyncService sourceService,
            DriftSnapshotService snapshotService,
            DriftIncrementalIngestionService ingestionService,
            IndexingService indexingService
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.alertRepository = alertRepository;
        this.updateService = updateService;
        this.sourceService = sourceService;
        this.snapshotService = snapshotService;
        this.ingestionService = ingestionService;
        this.indexingService = indexingService;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> refresh(
            long projectId,
            long alertId
    ) throws Exception {

        var rows = jdbc.queryForList(
                """
                SELECT *
                FROM drift_alerts
                WHERE id = ?
                  AND project_id = ?
                """,
                alertId,
                projectId
        );

        if (rows.size() != 1) {
            throw new IllegalArgumentException(
                    "Drift alert not found"
            );
        }

        var alert = rows.get(0);

        String baseSha =
                (String) alert.get("base_commit_sha");

        String headSha =
                (String) alert.get("head_commit_sha");

        String docId =
                (String) alert.get("doc_id");

        if (baseSha == null
                || !alertRepository.lockProjectAtBase(
                projectId, baseSha)) {
            throw new IllegalStateException(
                    "Project base commit has changed"
            );
        }

        alert = jdbc.queryForMap(
                """
                SELECT *
                FROM drift_alerts
                WHERE id = ?
                  AND project_id = ?
                FOR UPDATE
                """,
                alertId,
                projectId
        );

        if (!"OPEN".equals(alert.get("status"))) {
            throw new IllegalStateException(
                    "Alert is not OPEN"
            );
        }

        if (!"MAJOR_DRIFT".equals(
                alert.get("severity"))) {
            throw new IllegalStateException(
                    "Expected a major drift alert"
            );
        }

        Integer otherAlerts = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM drift_alerts
                WHERE project_id = ?
                   AND status = 'OPEN'
                   AND severity = 'MAJOR_DRIFT'
                   AND id <> ?
                """,
                Integer.class,
                projectId,
                alertId
        );

        if (otherAlerts != null && otherAlerts > 0) {
            throw new IllegalStateException(
                    "Other open alerts require batch refresh"
            );
        }

        String owner =
                (String) alert.get("source_owner");

        String repo =
                (String) alert.get("source_repo");

        String branch =
                (String) alert.get("source_branch");

        Object changedFilesJson =
                alert.get("changed_files");

        if (owner == null || repo == null
                || branch == null
                || changedFilesJson == null) {
            throw new IllegalStateException(
                    "Missing alert update context"
            );
        }

        List<String> allChangedFiles = mapper.readValue(
                changedFilesJson.toString(),
                new TypeReference<List<String>>() {}
        );

        // Chỉ gửi và kiểm tra đúng các file thuộc tài liệu (docId) của cảnh báo này
        List<String> docFiles = jdbc.queryForList(
                """
                SELECT DISTINCT n.file_path
                FROM doc_source_nodes dsn
                JOIN code_map_node_snapshots n
                  ON n.project_id = dsn.project_id
                 AND n.commit_sha = dsn.commit_sha
                 AND n.node_id = dsn.node_id
                WHERE dsn.project_id = ?
                  AND dsn.commit_sha = ?
                  AND dsn.doc_id = ?
                """,
                String.class,
                projectId,
                baseSha,
                docId
        );
        List<String> changedFiles = allChangedFiles.stream()
                .filter(f -> docFiles.stream().anyMatch(df -> df != null && df.replace('\\', '/').equalsIgnoreCase(f.replace('\\', '/'))))
                .toList();
        if (changedFiles.isEmpty()) {
            changedFiles = allChangedFiles;
        }

        // 1. Request updated documents from Group 2.1.
        var result = updateService.requestUpdatedDocuments(
                owner,
                repo,
                branch,
                headSha,
                changedFiles,
                docId
        );

        // 2. Validate unchanged code structure.
        if ("doc_overview".equals(docId)) {
            throw new IllegalStateException(
                    "Overview refresh requires full-project analysis"
            );
        }

        snapshotService.validateUnchangedStructure(
                projectId,
                baseSha,
                docId,
                changedFiles,
                result
        );

        snapshotService.validateUpdatedDocuments(
                projectId,
                baseSha,
                changedFiles,
                result
        );

        // 3. Synchronize source files.
        int totalFiles = sourceService.syncSource(
                projectId,
                owner,
                repo,
                headSha,
                changedFiles
        );

        // Verify source file coverage.
        Integer baseFiles = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM source_files
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                Integer.class,
                projectId,
                baseSha
        );

        if (baseFiles == null
                || totalFiles != baseFiles) {
            throw new IllegalStateException(
                    "Source file coverage mismatch"
            );
        }

        Integer missingFiles = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM source_files b
                LEFT JOIN source_files h
                  ON h.project_id = b.project_id
                 AND h.commit_sha = ?
                 AND h.file_path = b.file_path
                WHERE b.project_id = ?
                  AND b.commit_sha = ?
                  AND h.id IS NULL
                """,
                Integer.class,
                headSha,
                projectId,
                baseSha
        );

        if (missingFiles == null || missingFiles != 0) {
            throw new IllegalStateException(
                    "Head source files are incomplete"
            );
        }

        // 4. Create the new snapshot.
        var snapshot =
                snapshotService.copyUnchangedStructure(
                        projectId,
                        baseSha,
                        headSha
                );

        // 5. Update all function documents in changed files.
        int updatedDocuments = ingestionService.updateDocuments(
                projectId,
                baseSha,
                headSha,
                result
        );

        // 6. Move the project to the new revision.
        jdbc.update(
                """
                UPDATE projects
                SET latest_commit_sha = ?,
                    last_job_id = ?,
                    status = 'processing',
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """,
                headSha,
                result.jobId(),
                projectId
        );

        // 7. Index the project at the new revision.
        var stats = indexingService.indexProject(
                projectId,
                headSha
        );

        Integer documentCount = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM documents
                WHERE project_id = ?
                """,
                Integer.class,
                projectId
        );

        if (stats.totalDocuments() != documentCount
                || stats.indexedDocuments() != documentCount
                || stats.totalChunks() == 0
                || !stats.failedDocs().isEmpty()) {
            throw new IllegalStateException(
                    "Qdrant indexing is incomplete"
            );
        }

        // 8. Close the alert.
        int closed = jdbc.update(
                """
                UPDATE drift_alerts
                SET status = 'CLOSED',
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                  AND project_id = ?
                  AND status = 'OPEN'
                """,
                alertId,
                projectId
        );

        if (closed != 1) {
            throw new IllegalStateException(
                    "Cannot close drift alert"
            );
        }

        // 9. Clear stale status.
        jdbc.update(
                """
                UPDATE documents
                SET is_stale = 0,
                    stale_reason = NULL
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                projectId,
                docId
        );

        // 10. Mark the project as ready.
        jdbc.update(
                """
                UPDATE projects
                SET status = 'ready',
                    last_analyzed_at = CURRENT_TIMESTAMP,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """,
                projectId
        );

        return Map.ofEntries(
                Map.entry("project_id", projectId),
                Map.entry("alert_id", alertId),
                Map.entry("doc_id", docId),
                Map.entry("commit_sha", headSha),
                Map.entry("status", "CLOSED"),
                Map.entry("source_files", totalFiles),
                Map.entry("snapshot_nodes", snapshot.totalNodes()),
                Map.entry("snapshot_mappings", snapshot.totalMappings()),
                Map.entry("indexed_documents", stats.indexedDocuments()),
                Map.entry("project_status", "ready"),
                Map.entry("updated_documents", updatedDocuments),
                Map.entry("overview_preserved", true)
        );
    }
}
