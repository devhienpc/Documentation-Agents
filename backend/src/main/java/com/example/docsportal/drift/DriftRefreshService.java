package com.example.docsportal.drift;

import com.example.docsportal.client.Group21ConfigException;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.code.DriftDiffException;
import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.domain.DriftUpdateRepository;
import com.example.docsportal.domain.DriftUpdateRepository.JobStatusRow;
import com.example.docsportal.domain.DriftUpdateRepository.UpdateJob;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

@Service
public class DriftRefreshService {

    private static final Logger log = LoggerFactory.getLogger(DriftRefreshService.class);

    public record UpdateProgress(
            @JsonProperty("stage") String stage,
            @JsonProperty("percent") int percent,
            @JsonProperty("message") String message,
            @JsonProperty("elapsed_seconds") long elapsedSeconds
    ) {}

    public record UpdateFailureInfo(String errorCode, String errorMessage) {}

    private record ProgressEntry(
            String jobId,
            String stage,
            int percent,
            String message,
            Instant startedAt
    ) {
        UpdateProgress toDto() {
            long elapsed = Math.max(0L, Duration.between(startedAt, Instant.now()).toSeconds());
            return new UpdateProgress(stage, percent, message, elapsed);
        }
    }

    private record RefreshContext(
            long projectId,
            long alertId,
            String docId,
            String baseSha,
            String headSha,
            String owner,
            String repo,
            String branch,
            List<String> changedFiles
    ) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DriftAlertRepository alertRepository;
    private final DriftUpdateRepository updateRepository;
    private final DriftUpdateService updateService;
    private final DriftSourceSyncService sourceService;
    private final DriftSnapshotService snapshotService;
    private final DriftIncrementalIngestionService ingestionService;
    private final IndexingService indexingService;
    private final TransactionTemplate txTemplate;
    private final TransactionTemplate requiresNewTxTemplate;
    private final ExecutorService executor;

    private final ConcurrentHashMap<Long, ProgressEntry> progressByAlertId = new ConcurrentHashMap<>();

    @Autowired
    public DriftRefreshService(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            DriftAlertRepository alertRepository,
            DriftUpdateRepository updateRepository,
            DriftUpdateService updateService,
            DriftSourceSyncService sourceService,
            DriftSnapshotService snapshotService,
            DriftIncrementalIngestionService ingestionService,
            IndexingService indexingService,
            PlatformTransactionManager transactionManager
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.alertRepository = alertRepository;
        this.updateRepository = updateRepository;
        this.updateService = updateService;
        this.sourceService = sourceService;
        this.snapshotService = snapshotService;
        this.ingestionService = ingestionService;
        this.indexingService = indexingService;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTxTemplate = new TransactionTemplate(transactionManager);
        this.requiresNewTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread t = new Thread(runnable, "drift-refresh-worker");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdownExecutor() {
        executor.shutdownNow();
    }

    /**
     * Khởi chạy luồng Cập nhật bất đồng bộ:
     * - Ghi ngay analysis_jobs.status = 'processing' và drift_alerts.status = 'UPDATING' + update_job_id
     *   để người dùng F5 giữa chừng vẫn thấy đúng trạng thái đang cập nhật.
     * - Trả về ngay payload tiến trình (HTTP 202) và xử lý phần nặng ở nền.
     * - Nếu lỗi ở bất kỳ bước nào: hoàn nguyên cảnh báo về OPEN, giữ nguyên dữ liệu cũ và lưu lý do lỗi.
     */
    public Map<String, Object> startAsyncRefresh(long projectId, long alertId) throws Exception {
        // Kiểm tra idempotent: nếu cảnh báo đang UPDATING thì trả lại luôn job hiện tại + tiến trình
        Map<String, Object> existing = findAlertRow(projectId, alertId);
        if (existing == null) {
            throw new IllegalArgumentException("Không tìm thấy cảnh báo Doc-Drift #" + alertId);
        }
        String currentStatus = asString(existing.get("status"));
        String existingJobId = asString(existing.get("update_job_id"));
        String headShaExisting = asString(existing.get("head_commit_sha"));
        if ("UPDATING".equalsIgnoreCase(currentStatus) && existingJobId != null && !existingJobId.isBlank()) {
            ProgressEntry entry = progressByAlertId.get(alertId);
            UpdateProgress progress = entry != null
                    ? entry.toDto()
                    : new UpdateProgress("waiting_group21", 15, "Đang tiếp tục cập nhật tài liệu...", 0);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("project_id", projectId);
            body.put("alert_id", alertId);
            body.put("doc_id", existing.get("doc_id"));
            body.put("job_id", existingJobId);
            body.put("status", "UPDATING");
            body.put("alert_status", "UPDATING");
            body.put("commit_sha", headShaExisting);
            body.put("progress", progress);
            return body;
        }

        // Xác thực cảnh báo & context trong transaction ngắn trước khi gọi Group 2.1
        RefreshContext ctx = txTemplate.execute(tx -> loadAndValidateContext(projectId, alertId));
        if (ctx == null) {
            throw new IllegalStateException("Không thể khởi tạo ngữ cảnh cập nhật cho cảnh báo #" + alertId);
        }

        // Gọi Group 2.1 khởi tạo job phân tích tăng dần (ngoài DB lock)
        String jobId;
        try {
            jobId = updateService.startUpdate(
                    ctx.owner(),
                    ctx.repo(),
                    ctx.branch(),
                    ctx.headSha(),
                    ctx.changedFiles()
            );
        } catch (Exception ex) {
            // Lưu vết job thất bại không thành công khi chưa có job_id? Không ghi đè dữ liệu cũ, ném lỗi rõ mã
            throw ex;
        }

        UpdateJob job = new UpdateJob(projectId, jobId, ctx.headSha());
        // Lưu analysis_jobs='processing' và drift_alerts='UPDATING' + update_job_id trước khi trả 202
        try {
            txTemplate.executeWithoutResult(tx -> {
                if (!alertRepository.lockProjectAtBase(projectId, ctx.baseSha())) {
                    throw new IllegalStateException("Commit gốc của dự án đã thay đổi, không thể cập nhật.");
                }
                updateRepository.startJob(job, List.of(alertId));
            });
        } catch (Exception ex) {
            log.warn("Không thể khóa cảnh báo #{} cho job {}: {}", alertId, jobId, ex.getMessage());
            throw ex;
        }

        Instant startedAt = Instant.now();
        ProgressEntry initial = new ProgressEntry(
                jobId,
                "waiting_group21",
                15,
                "Đang chờ dịch vụ phân tích sinh lại tài liệu...",
                startedAt
        );
        progressByAlertId.put(alertId, initial);

        executor.submit(() -> runRefreshInBackground(ctx, job, startedAt));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("project_id", projectId);
        body.put("alert_id", alertId);
        body.put("doc_id", ctx.docId());
        body.put("job_id", jobId);
        body.put("status", "UPDATING");
        body.put("alert_status", "UPDATING");
        body.put("commit_sha", ctx.headSha());
        body.put("progress", initial.toDto());
        return body;
    }

    /**
     * Đọc trạng thái cập nhật hiện tại của một cảnh báo (phục vụ polling và khôi phục sau khi F5).
     */
    public Map<String, Object> getUpdateStatus(long projectId, long alertId) {
        Map<String, Object> alert = findAlertRow(projectId, alertId);
        if (alert == null) {
            throw new IllegalArgumentException("Không tìm thấy cảnh báo Doc-Drift #" + alertId);
        }

        String alertStatus = asString(alert.get("status"));
        String docId = asString(alert.get("doc_id"));
        String headSha = asString(alert.get("head_commit_sha"));
        String updateJobId = asString(alert.get("update_job_id"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("project_id", projectId);
        body.put("alert_id", alertId);
        body.put("doc_id", docId);
        body.put("commit_sha", headSha);
        body.put("alert_status", alertStatus);
        body.put("job_id", updateJobId);

        if ("UPDATING".equalsIgnoreCase(alertStatus)) {
            ProgressEntry entry = progressByAlertId.get(alertId);
            UpdateProgress progress = (entry != null && (updateJobId == null || updateJobId.equals(entry.jobId())))
                    ? entry.toDto()
                    : new UpdateProgress("waiting_group21", 20, "Đang cập nhật tài liệu...", 0);
            body.put("status", "UPDATING");
            body.put("progress", progress);
            return body;
        }

        if ("RESOLVED".equalsIgnoreCase(alertStatus)) {
            body.put("status", "RESOLVED");
            body.put("progress", new UpdateProgress("done", 100, "Đã cập nhật tài liệu thành công.", 0));
            return body;
        }

        // Cảnh báo đang OPEN (hoặc DISMISSED): kiểm tra lần cập nhật gần nhất có lỗi không
        JobStatusRow failedJob = headSha != null
                ? updateRepository.findLatestFailedJob(projectId, headSha)
                : null;
        if (failedJob != null && "OPEN".equalsIgnoreCase(alertStatus)) {
            body.put("status", "FAILED");
            body.put("job_id", failedJob.jobId());
            body.put("error_code", failedJob.errorCode());
            body.put("error_message", failedJob.errorMessage());
            body.put("message", failedJob.errorMessage());
            return body;
        }

        body.put("status", alertStatus != null ? alertStatus : "OPEN");
        return body;
    }

    private void runRefreshInBackground(RefreshContext ctx, UpdateJob job, Instant startedAt) {
        try {
            updateProgress(ctx.alertId(), job.jobId(), "waiting_group21", 20,
                    "Đang chờ dịch vụ phân tích sinh lại tài liệu...", startedAt);

            JobResult result = updateService.awaitUpdate(
                    job.jobId(),
                    ctx.headSha(),
                    List.of(ctx.docId())
            );

            updateProgress(ctx.alertId(), job.jobId(), "validating", 40,
                    "Đang kiểm tra cấu trúc mã nguồn và tài liệu trả về...", startedAt);

            snapshotService.validateUnchangedStructure(
                    ctx.projectId(),
                    ctx.baseSha(),
                    ctx.docId(),
                    ctx.changedFiles(),
                    result
            );

            snapshotService.validateUpdatedDocuments(
                    ctx.projectId(),
                    ctx.baseSha(),
                    ctx.changedFiles(),
                    result
            );

            updateProgress(ctx.alertId(), job.jobId(), "syncing_source", 55,
                    "Đang đồng bộ mã nguồn từ GitHub...", startedAt);

            int totalFiles = sourceService.syncSource(
                    ctx.projectId(),
                    ctx.owner(),
                    ctx.repo(),
                    ctx.headSha(),
                    ctx.changedFiles()
            );

            if (totalFiles <= 0) {
                throw new IllegalStateException("Không đồng bộ được tệp mã nguồn nào từ GitHub.");
            }

            String rawResultJson = mapper.writeValueAsString(result);

            txTemplate.executeWithoutResult(tx -> {
                if (!alertRepository.lockProjectAtBase(ctx.projectId(), ctx.baseSha())) {
                    throw new IllegalStateException("Commit gốc của dự án đã thay đổi.");
                }

                updateProgress(ctx.alertId(), job.jobId(), "updating_snapshot", 70,
                        "Đang tạo snapshot mã nguồn mới...", startedAt);

                snapshotService.copyUnchangedStructure(
                        ctx.projectId(),
                        ctx.baseSha(),
                        ctx.headSha()
                );

                updateProgress(ctx.alertId(), job.jobId(), "updating_docs", 80,
                        "Đang cập nhật nội dung tài liệu...", startedAt);

                try {
                    ingestionService.updateDocuments(
                            ctx.projectId(),
                            ctx.baseSha(),
                            ctx.headSha(),
                            result
                    );
                } catch (RuntimeException rex) {
                    throw rex;
                } catch (Exception ex) {
                    throw new IllegalStateException("Lỗi lưu tài liệu mới: " + ex.getMessage(), ex);
                }

                jdbc.update(
                        """
                        UPDATE projects
                        SET latest_commit_sha = ?,
                            last_job_id = ?,
                            status = 'processing',
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ?
                        """,
                        ctx.headSha(),
                        job.jobId(),
                        ctx.projectId()
                );

                updateProgress(ctx.alertId(), job.jobId(), "indexing", 90,
                        "Đang lập chỉ mục tìm kiếm Qdrant...", startedAt);

                var stats = indexingService.indexProject(
                        ctx.projectId(),
                        ctx.headSha()
                );

                Integer documentCount = jdbc.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM documents
                        WHERE project_id = ?
                        """,
                        Integer.class,
                        ctx.projectId()
                );

                if (documentCount == null
                        || stats.totalDocuments() != documentCount
                        || stats.indexedDocuments() != documentCount
                        || stats.totalChunks() == 0
                        || !stats.failedDocs().isEmpty()) {
                    throw new IllegalStateException("Lập chỉ mục Qdrant chưa đầy đủ.");
                }

                updateProgress(ctx.alertId(), job.jobId(), "finalizing", 98,
                        "Đang hoàn tất và đóng cảnh báo...", startedAt);

                updateRepository.markJobDone(job, rawResultJson);

                int resolved = updateRepository.resolveAlerts(job);
                if (resolved != 1) {
                    throw new IllegalStateException("Không thể đóng cảnh báo #" + ctx.alertId());
                }

                jdbc.update(
                        """
                        UPDATE drift_alerts
                        SET status = 'DISMISSED',
                            updated_at = CURRENT_TIMESTAMP
                        WHERE project_id = ?
                          AND status = 'OPEN'
                          AND UPPER(severity) <> 'MAJOR_DRIFT'
                          AND base_commit_sha = ?
                        """,
                        ctx.projectId(),
                        ctx.baseSha()
                );

                updateRepository.clearDocumentStale(ctx.projectId(), ctx.docId());

                jdbc.update(
                        """
                        UPDATE projects
                        SET status = 'ready',
                            last_analyzed_at = CURRENT_TIMESTAMP,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = ?
                        """,
                        ctx.projectId()
                );
            });

            progressByAlertId.remove(ctx.alertId());
            log.info("Hoàn tất cập nhật tài liệu bất đồng bộ: projectId={}, alertId={}, jobId={}, headSha={}",
                    ctx.projectId(), ctx.alertId(), job.jobId(), ctx.headSha());
        } catch (Throwable ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            UpdateFailureInfo failure = classifyUpdateFailure(ex);
            log.error("Cập nhật tài liệu thất bại: projectId={}, alertId={}, jobId={}, code={}, message={}",
                    ctx.projectId(), ctx.alertId(), job.jobId(), failure.errorCode(), failure.errorMessage(), ex);
            revertFailedUpdate(job, failure.errorCode(), failure.errorMessage());
            progressByAlertId.remove(ctx.alertId());
        }
    }

    private void revertFailedUpdate(UpdateJob job, String errorCode, String errorMessage) {
        try {
            requiresNewTxTemplate.executeWithoutResult(tx -> {
                updateRepository.markJobFailed(job, errorCode, errorMessage);
                updateRepository.restoreProjectReadyIfNoActiveJobs(job.projectId());
            });
        } catch (Exception revertEx) {
            log.error("Không thể hoàn nguyên cảnh báo cho job {}: {}", job.jobId(), revertEx.getMessage(), revertEx);
        }
    }

    private void updateProgress(long alertId, String jobId, String stage, int percent, String message, Instant startedAt) {
        progressByAlertId.put(alertId, new ProgressEntry(jobId, stage, percent, message, startedAt));
    }

    private RefreshContext loadAndValidateContext(long projectId, long alertId) {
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
            throw new IllegalArgumentException("Không tìm thấy cảnh báo Doc-Drift #" + alertId);
        }

        var alert = rows.get(0);
        String baseSha = asString(alert.get("base_commit_sha"));
        String headSha = asString(alert.get("head_commit_sha"));
        String docId = asString(alert.get("doc_id"));

        if (baseSha == null || !alertRepository.lockProjectAtBase(projectId, baseSha)) {
            throw new IllegalStateException("Commit gốc của dự án đã thay đổi.");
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

        String status = asString(alert.get("status"));
        if (!"OPEN".equalsIgnoreCase(status)) {
            throw new IllegalStateException("Cảnh báo không ở trạng thái OPEN (hiện tại: " + status + ").");
        }

        if (!"MAJOR_DRIFT".equalsIgnoreCase(asString(alert.get("severity")))) {
            throw new IllegalStateException("Chỉ hỗ trợ cập nhật cho cảnh báo MAJOR_DRIFT.");
        }

        if ("doc_overview".equals(docId)) {
            throw new IllegalStateException("Cập nhật tài liệu tổng quan (doc_overview) cần phân tích lại toàn bộ dự án.");
        }

        Integer otherAlerts = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM drift_alerts
                WHERE project_id = ?
                  AND status IN ('OPEN', 'UPDATING')
                  AND severity = 'MAJOR_DRIFT'
                  AND id <> ?
                """,
                Integer.class,
                projectId,
                alertId
        );

        if (otherAlerts != null && otherAlerts > 0) {
            throw new IllegalStateException("Đang có cảnh báo MAJOR_DRIFT khác mở hoặc đang cập nhật.");
        }

        String owner = asString(alert.get("source_owner"));
        String repo = asString(alert.get("source_repo"));
        String branch = asString(alert.get("source_branch"));
        Object changedFilesJson = alert.get("changed_files");

        if (owner == null || repo == null || branch == null || changedFilesJson == null) {
            throw new IllegalStateException("Thiếu ngữ cảnh cập nhật (owner/repo/branch/changed_files) của cảnh báo.");
        }

        List<String> allChangedFiles;
        try {
            allChangedFiles = mapper.readValue(
                    changedFilesJson.toString(),
                    new TypeReference<List<String>>() {}
            );
        } catch (Exception ex) {
            throw new IllegalStateException("Không đọc được danh sách changed_files của cảnh báo.", ex);
        }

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
                .filter(f -> docFiles.stream().anyMatch(
                        df -> df != null && df.replace('\\', '/').equalsIgnoreCase(f.replace('\\', '/'))))
                .toList();
        if (changedFiles.isEmpty()) {
            changedFiles = allChangedFiles;
        }

        return new RefreshContext(projectId, alertId, docId, baseSha, headSha, owner, repo, branch, changedFiles);
    }

    private Map<String, Object> findAlertRow(long projectId, long alertId) {
        var rows = jdbc.queryForList(
                """
                SELECT id, project_id, doc_id, status, severity, base_commit_sha, head_commit_sha, update_job_id
                FROM drift_alerts
                WHERE id = ?
                  AND project_id = ?
                """,
                alertId,
                projectId
        );
        return rows.isEmpty() ? null : rows.get(0);
    }

    public static UpdateFailureInfo classifyUpdateFailure(Throwable ex) {
        if (ex instanceof DriftDiffException diffEx) {
            return new UpdateFailureInfo(diffEx.getErrorCode(), diffEx.getMessage());
        }
        if (ex instanceof Group21JobFailedException gEx) {
            String rawCode = gEx.errorCode() == null ? "" : gEx.errorCode().trim().toUpperCase(Locale.ROOT);
            String normalizedCode = switch (rawCode) {
                case "RATE_LIMIT", "RATE_LIMITED", "GITHUB_RATE_LIMITED", "TOO_MANY_REQUESTS" ->
                        DriftDiffException.CODE_GITHUB_RATE_LIMITED;
                case "NOT_FOUND", "COMMIT_NOT_FOUND", "REPO_NOT_FOUND", "BRANCH_NOT_FOUND" ->
                        DriftDiffException.CODE_NOT_FOUND;
                case "DIFF_TRUNCATED", "DIFF_TOO_LARGE" ->
                        DriftDiffException.CODE_DIFF_TRUNCATED;
                case "GITHUB_UNAVAILABLE", "PRIVATE_REPO", "UNAUTHORIZED", "FORBIDDEN", "CLONE_FAILED" ->
                        DriftDiffException.CODE_GITHUB_UNAVAILABLE;
                default -> rawCode.isEmpty() ? "UPSTREAM_FAILED" : rawCode;
            };
            String msg = (gEx.errorMessage() == null || gEx.errorMessage().isBlank())
                    ? "Dịch vụ phân tích báo lỗi (" + normalizedCode + ")."
                    : gEx.errorMessage();
            return new UpdateFailureInfo(normalizedCode, msg);
        }
        if (ex instanceof Group21ConfigException cfgEx) {
            return new UpdateFailureInfo("GROUP21_CONFIG_ERROR", cfgEx.getMessage());
        }
        if (ex instanceof RestClientResponseException httpEx) {
            int code = httpEx.getStatusCode().value();
            if (code == 404) {
                return new UpdateFailureInfo(DriftDiffException.CODE_NOT_FOUND,
                        "Không tìm thấy job, repository hoặc commit trên dịch vụ phân tích (HTTP 404).");
            }
            if (code == 429) {
                return new UpdateFailureInfo(DriftDiffException.CODE_GITHUB_RATE_LIMITED,
                        "Dịch vụ phân tích hoặc GitHub đang giới hạn tần suất (HTTP 429). Vui lòng thử lại sau.");
            }
            if (code == 401 || code == 403 || code == 502 || code == 503 || code == 504) {
                return new UpdateFailureInfo(DriftDiffException.CODE_GITHUB_UNAVAILABLE,
                        "Dịch vụ phân tích hoặc GitHub tạm thời không khả dụng (HTTP " + code + ").");
            }
            return new UpdateFailureInfo("GROUP21_HTTP_ERROR",
                    "Dịch vụ phân tích trả về lỗi HTTP " + code + ": " + httpEx.getStatusText());
        }
        if (ex instanceof TimeoutException) {
            return new UpdateFailureInfo("UPDATE_TIMEOUT",
                    "Quá thời gian chờ dịch vụ phân tích hoàn tất cập nhật. Dữ liệu cũ được giữ nguyên.");
        }
        if (ex instanceof InterruptedException) {
            return new UpdateFailureInfo("UPDATE_INTERRUPTED",
                    "Tiến trình cập nhật bị gián đoạn. Dữ liệu cũ được giữ nguyên.");
        }
        String msg = ex.getMessage();
        return new UpdateFailureInfo(
                "UPDATE_FAILED",
                (msg == null || msg.isBlank()) ? "Cập nhật tài liệu thất bại. Dữ liệu cũ được giữ nguyên." : msg
        );
    }

    private static String asString(Object value) {
        return value == null ? null : value.toString();
    }

    /**
     * Luồng cập nhật đồng bộ (giữ tương thích ngược cho các lời gọi trực tiếp).
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> refresh(
            long projectId,
            long alertId
    ) throws Exception {
        RefreshContext ctx = loadAndValidateContext(projectId, alertId);

        // 1. Request updated documents from Group 2.1.
        var result = updateService.requestUpdatedDocuments(
                ctx.owner(),
                ctx.repo(),
                ctx.branch(),
                ctx.headSha(),
                ctx.changedFiles(),
                ctx.docId()
        );

        // 2. Validate unchanged code structure.
        snapshotService.validateUnchangedStructure(
                projectId,
                ctx.baseSha(),
                ctx.docId(),
                ctx.changedFiles(),
                result
        );

        snapshotService.validateUpdatedDocuments(
                projectId,
                ctx.baseSha(),
                ctx.changedFiles(),
                result
        );

        // 3. Synchronize source files.
        int totalFiles = sourceService.syncSource(
                projectId,
                ctx.owner(),
                ctx.repo(),
                ctx.headSha(),
                ctx.changedFiles()
        );

        if (totalFiles <= 0) {
            throw new IllegalStateException("No source files synchronized");
        }

        // 4. Create the new snapshot.
        var snapshot = snapshotService.copyUnchangedStructure(
                projectId,
                ctx.baseSha(),
                ctx.headSha()
        );

        // 5. Update all function documents in changed files.
        int updatedDocuments = ingestionService.updateDocuments(
                projectId,
                ctx.baseSha(),
                ctx.headSha(),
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
                ctx.headSha(),
                result.jobId(),
                projectId
        );

        // 7. Index the project at the new revision.
        var stats = indexingService.indexProject(projectId, ctx.headSha());

        Integer documentCount = jdbc.queryForObject(
                """
                SELECT COUNT(*)
                FROM documents
                WHERE project_id = ?
                """,
                Integer.class,
                projectId
        );

        if (documentCount == null
                || stats.totalDocuments() != documentCount
                || stats.indexedDocuments() != documentCount
                || stats.totalChunks() == 0
                || !stats.failedDocs().isEmpty()) {
            throw new IllegalStateException("Qdrant indexing is incomplete");
        }

        // 8. Resolve the alert (khớp bộ lọc 'RESOLVED' của giao diện /drift).
        int closed = jdbc.update(
                """
                UPDATE drift_alerts
                SET status = 'RESOLVED',
                    update_job_id = NULL,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                  AND project_id = ?
                  AND status = 'OPEN'
                """,
                alertId,
                projectId
        );

        if (closed != 1) {
            throw new IllegalStateException("Cannot close drift alert");
        }

        // 8b. Tự động đóng các cảnh báo MINOR cũ thuộc baseSha vì dự án đã cập nhật lên headSha.
        jdbc.update(
                """
                UPDATE drift_alerts
                SET status = 'DISMISSED',
                    updated_at = CURRENT_TIMESTAMP
                WHERE project_id = ?
                  AND status = 'OPEN'
                  AND UPPER(severity) <> 'MAJOR_DRIFT'
                  AND base_commit_sha = ?
                """,
                projectId,
                ctx.baseSha()
        );

        // 9. Clear stale status.
        updateRepository.clearDocumentStale(projectId, ctx.docId());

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
                Map.entry("doc_id", ctx.docId()),
                Map.entry("commit_sha", ctx.headSha()),
                Map.entry("status", "RESOLVED"),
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
