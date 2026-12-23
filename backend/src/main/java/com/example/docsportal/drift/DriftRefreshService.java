package com.example.docsportal.drift;

import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.domain.DriftUpdateRepository;
import com.example.docsportal.domain.DriftUpdateRepository.UpdateJob;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class DriftRefreshService {

    private static final Logger log = LoggerFactory.getLogger(DriftRefreshService.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DriftUpdateRepository repository;
    private final DriftUpdateService updateService;
    private final DriftSourceSyncService sourceService;
    private final DriftSnapshotService snapshotService;
    private final DriftIncrementalIngestionService ingestionService;
    private final IndexingService indexingService;
    private final TransactionTemplate transactions;

    public DriftRefreshService(JdbcTemplate jdbc, ObjectMapper mapper,
                               DriftUpdateRepository repository, DriftUpdateService updateService,
                               DriftSourceSyncService sourceService, DriftSnapshotService snapshotService,
                               DriftIncrementalIngestionService ingestionService, IndexingService indexingService,
                               TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.repository = repository;
        this.updateService = updateService;
        this.sourceService = sourceService;
        this.snapshotService = snapshotService;
        this.ingestionService = ingestionService;
        this.indexingService = indexingService;
        this.transactions = transactions;
    }

    private record UpdateContext(String baseSha, String headSha, String owner, String repo, String branch,
                                 List<String> changedFiles, List<Long> alertIds, List<String> docIds) {}

    public Map<String, Object> refresh(long projectId, long alertId) throws Exception {
        UpdateJob job = transactions.execute(tx -> startJob(projectId, alertId));
        return finishJob(job, alertId);
    }

    private UpdateJob startJob(long projectId, long alertId) {
        String currentSha = (String) repository.lockProject(projectId).get("latest_commit_sha");
        var alerts = repository.lockOpenAlerts(projectId);
        var selected = alerts.stream()
                .filter(row -> ((Number) row.get("id")).longValue() == alertId)
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Open drift alert not found"));

        if (alerts.stream().anyMatch(row -> !"OPEN".equals(row.get("status")))) {
            throw new IllegalStateException("A drift update is already processing");
        }

        UpdateContext context = contextFor(alerts, selected);
        requireBase(currentSha, context.baseSha());

        String jobId = updateService.startUpdate(context.owner(), context.repo(), context.branch(),
                context.headSha(), context.changedFiles());
        var job = new UpdateJob(projectId, jobId, context.headSha());
        repository.startJob(job, context.alertIds());
        return job;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverProcessingJobs() {
        for (UpdateJob job : repository.findProcessingJobs()) {
            try {
                finishJob(job, null);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                log.warn("Cannot recover drift job {}", job.jobId(), ex);
            }
        }
    }

    private Map<String, Object> finishJob(UpdateJob job, Long requestedAlertId) throws Exception {
        try {
            UpdateContext context = transactions.execute(tx -> {
                String currentSha = (String) repository.lockProject(job.projectId()).get("latest_commit_sha");
                UpdateContext saved = loadJobContext(job);
                requireBase(currentSha, saved.baseSha());
                return saved;
            });

            JobResult result = updateService.awaitUpdate(job.jobId(), job.commitSha(), context.docIds());
            return transactions.execute(tx -> applyUpdate(job, context, requestedAlertId, result));
        } catch (Exception ex) {
            String code = ex instanceof Group21JobFailedException failed
                    ? failed.errorCode() : ex.getClass().getSimpleName();
            transactions.executeWithoutResult(tx -> {
                repository.lockProject(job.projectId());
                repository.markJobFailed(job, code, ex.getMessage());
            });
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw ex;
        }
    }

    private UpdateContext loadJobContext(UpdateJob job) {
        if (!repository.isProcessing(job)) {
            throw new IllegalStateException("Drift job is no longer processing");
        }
        var alerts = repository.lockJobAlerts(job);
        if (alerts.isEmpty()) {
            throw new IllegalStateException("No alerts associated with drift job");
        }
        UpdateContext context = contextFor(alerts, alerts.getFirst());
        if (!job.commitSha().equalsIgnoreCase(context.headSha())) {
            throw new IllegalStateException("Drift job commit does not match alert");
        }
        return context;
    }

    private UpdateContext contextFor(List<Map<String, Object>> alerts, Map<String, Object> selected) {
        String base = (String) selected.get("base_commit_sha");
        String head = (String) selected.get("head_commit_sha");
        String owner = (String) selected.get("source_owner");
        String repo = (String) selected.get("source_repo");
        String branch = (String) selected.get("source_branch");

        if (base == null || head == null || base.equalsIgnoreCase(head)) {
            throw new IllegalStateException("Invalid drift commit pair");
        }
        if (owner == null || repo == null || branch == null) {
            throw new IllegalStateException("Missing alert update context");
        }
        List<String> files = readChangedFiles(selected.get("changed_files"));
        for (var row : alerts) {
            if (!"MAJOR_DRIFT".equals(row.get("severity"))
                    || !Objects.equals(base, row.get("base_commit_sha"))
                    || !Objects.equals(head, row.get("head_commit_sha"))
                    || !Objects.equals(owner, row.get("source_owner"))
                    || !Objects.equals(repo, row.get("source_repo"))
                    || !Objects.equals(branch, row.get("source_branch"))
                    || !files.equals(readChangedFiles(row.get("changed_files")))) {
                throw new IllegalStateException("Open alerts belong to different drift cases");
            }
            if (!(row.get("doc_id") instanceof String docId) || docId.isBlank()) {
                throw new IllegalStateException("Missing alert document ID");
            }
        }
        List<Long> alertIds = alerts.stream().map(row -> ((Number) row.get("id")).longValue()).toList();
        List<String> docIds = alerts.stream().map(row -> (String) row.get("doc_id")).distinct().toList();
        return new UpdateContext(base, head, owner, repo, branch, files, alertIds, docIds);
    }

    private List<String> readChangedFiles(Object json) {
        if (json == null) {
            return List.of();
        }
        try {
            var type = new TypeReference<List<String>>() {};
            List<String> files = json instanceof byte[] bytes
                    ? mapper.readValue(bytes, type) : mapper.readValue(json.toString(), type);
            return files == null ? List.of() : List.copyOf(files);
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid alert changed_files", ex);
        }
    }

    private void requireBase(String currentSha, String baseSha) {
        if (!baseSha.equalsIgnoreCase(currentSha)) {
            throw new IllegalStateException("Project base commit has changed");
        }
    }

    private Map<String, Object> applyUpdate(UpdateJob job, UpdateContext context, Long requestedAlertId,
                                            JobResult result) {
        long projectId = job.projectId();
        String baseSha = context.baseSha();
        String headSha = context.headSha();
        String currentSha = (String) repository.lockProject(projectId).get("latest_commit_sha");
        requireBase(currentSha, baseSha);
        if (!context.equals(loadJobContext(job))
                || repository.lockOpenAlerts(projectId).size() != context.alertIds().size()) {
            throw new IllegalStateException("Drift alerts changed while updating");
        }

        int totalFiles = sourceService.syncSource(projectId, context.owner(), context.repo(),
                headSha, context.changedFiles());
        verifySourceCoverage(projectId, baseSha, headSha, totalFiles);

        List<String> changedFiles = context.changedFiles();
        if (changedFiles.isEmpty()) {
            List<String> detectedFiles = new ArrayList<>();
            jdbc.query("""
                    SELECT h.file_path, h.content AS head_content, b.content AS base_content
                    FROM source_files h JOIN source_files b
                      ON b.project_id = h.project_id AND b.file_path = h.file_path
                    WHERE h.project_id = ? AND h.commit_sha = ? AND b.commit_sha = ?
                    ORDER BY h.file_path
                    """, rs -> {
                if (!Objects.equals(rs.getString("head_content"), rs.getString("base_content"))) {
                    detectedFiles.add(rs.getString("file_path"));
                }
            }, projectId, headSha, baseSha);
            changedFiles = detectedFiles;
        }

        for (String docId : context.docIds()) {
            snapshotService.validateUnchangedStructure(projectId, baseSha, docId, changedFiles, result);
        }
        var snapshot = snapshotService.copyUnchangedStructure(projectId, baseSha, headSha);

        try {
            for (String docId : context.docIds()) {
                ingestionService.updateDocument(projectId, baseSha, headSha, docId, result);
            }
            repository.markJobDone(job, result.rawJson() == null ? mapper.writeValueAsString(result) : result.rawJson());
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot persist drift update", ex);
        }

        // DbDocumentSource reads the new revision through latest_commit_sha.
        jdbc.update("""
                UPDATE projects SET latest_commit_sha = ?, current_commit_sha = ?, last_job_id = ?
                WHERE id = ?
                """, headSha, headSha, job.jobId(), projectId);

        var stats = indexingService.indexProject(projectId, headSha);
        Integer documentCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM documents WHERE project_id = ?", Integer.class, projectId);
        if (stats.totalDocuments() != documentCount || stats.indexedDocuments() != documentCount
                || stats.totalChunks() == 0 || !stats.failedDocs().isEmpty()) {
            throw new IllegalStateException("Qdrant indexing is incomplete");
        }

        int resolved = repository.resolveAlerts(job);
        if (resolved != context.alertIds().size()) {
            throw new IllegalStateException("Cannot close drift alerts");
        }
        for (String docId : context.docIds()) {
            repository.clearDocumentStale(projectId, docId);
        }
        jdbc.update("""
                UPDATE projects p
                SET status = 'ready', last_analyzed_at = CURRENT_TIMESTAMP,
                    is_stale = EXISTS (SELECT 1 FROM documents d WHERE d.project_id = p.id AND d.is_stale = 1)
                WHERE id = ?
                """, projectId);

        long alertId = requestedAlertId == null ? context.alertIds().getFirst() : requestedAlertId;
        String docId = jdbc.queryForObject(
                "SELECT doc_id FROM drift_alerts WHERE project_id = ? AND id = ?", String.class, projectId, alertId);
        return Map.ofEntries(
                Map.entry("project_id", projectId),
                Map.entry("alert_id", alertId),
                Map.entry("doc_id", docId),
                Map.entry("commit_sha", headSha),
                Map.entry("job_id", job.jobId()),
                Map.entry("status", "RESOLVED"),
                Map.entry("resolved_alerts", resolved),
                Map.entry("source_files", totalFiles),
                Map.entry("snapshot_nodes", snapshot.totalNodes()),
                Map.entry("snapshot_mappings", snapshot.totalMappings()),
                Map.entry("indexed_documents", stats.indexedDocuments()),
                Map.entry("project_status", "ready"));
    }

    private void verifySourceCoverage(long projectId, String baseSha, String headSha, int totalFiles) {
        Integer baseFiles = jdbc.queryForObject("""
                SELECT COUNT(*) FROM source_files WHERE project_id = ? AND commit_sha = ?
                """, Integer.class, projectId, baseSha);
        Integer missingFiles = jdbc.queryForObject("""
                SELECT COUNT(*) FROM source_files b
                LEFT JOIN source_files h ON h.project_id = b.project_id
                  AND h.commit_sha = ? AND h.file_path = b.file_path
                WHERE b.project_id = ? AND b.commit_sha = ? AND h.id IS NULL
                """, Integer.class, headSha, projectId, baseSha);
        if (baseFiles == null || totalFiles != baseFiles || missingFiles == null || missingFiles != 0) {
            throw new IllegalStateException("Head source file coverage mismatch");
        }
    }
}
