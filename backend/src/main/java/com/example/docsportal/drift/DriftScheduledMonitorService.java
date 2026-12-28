package com.example.docsportal.drift;

import com.example.docsportal.code.GitErrorClassifier;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Tác vụ cron tự động theo dõi các dự án có trong kho theo đúng nhánh đang theo dõi.
 * Mặc định chạy lúc 00:00 hằng ngày (Asia/Ho_Chi_Minh):
 * - Kiểm tra commit HEAD mới nhất trên remote của đúng nhánh đó bằng git ls-remote.
 * - Nếu có commit mới (khác latest_commit_sha và chưa từng tạo cảnh báo cho cặp base->head),
 *   chạy DriftAnalysisService + DriftClassificationService để gắn nhãn thay đổi (MAJOR_DRIFT / MINOR / NO_CHANGE)
 *   và lưu cảnh báo vào drift_alerts mà không ghi đè tài liệu gốc.
 */
@Service
public class DriftScheduledMonitorService {

    private static final Logger log = LoggerFactory.getLogger(DriftScheduledMonitorService.class);
    private static final long GIT_LS_REMOTE_TIMEOUT_SECONDS = 30;

    private final JdbcTemplate jdbcTemplate;
    private final DriftAnalysisService driftAnalysisService;
    private final DriftClassificationService driftClassificationService;
    private final RemoteHeadResolver remoteHeadResolver;
    private final boolean enabled;
    private final String cronExpression;
    private final String timeZone;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<MonitorRunSummary> lastSummary = new AtomicReference<>();

    @FunctionalInterface
    public interface RemoteHeadResolver {
        String resolveHeadSha(String repoUrl, String branch) throws IOException, InterruptedException;
    }

    public record TrackedProject(
            long projectId,
            String name,
            String repoUrl,
            String branch,
            String latestCommitSha
    ) {}

    public record ProjectCheckResult(
            long projectId,
            String name,
            String branch,
            String baseCommitSha,
            String remoteHeadSha,
            String outcome,
            String driftStatus,
            int affectedDocsCount,
            String message
    ) {}

    public record MonitorRunSummary(
            Instant startedAt,
            Instant finishedAt,
            int totalProjects,
            int checkedNewCommits,
            int upToDate,
            int alreadyAlerted,
            int failed,
            List<ProjectCheckResult> results
    ) {}

    @Autowired
    public DriftScheduledMonitorService(
            JdbcTemplate jdbcTemplate,
            DriftAnalysisService driftAnalysisService,
            DriftClassificationService driftClassificationService,
            @Value("${drift.monitor.enabled:true}") boolean enabled,
            @Value("${drift.monitor.cron:0 0 0 * * *}") String cronExpression,
            @Value("${drift.monitor.zone:Asia/Ho_Chi_Minh}") String timeZone
    ) {
        this(
                jdbcTemplate,
                driftAnalysisService,
                driftClassificationService,
                DriftScheduledMonitorService::resolveHeadShaViaGit,
                enabled,
                cronExpression,
                timeZone
        );
    }

    DriftScheduledMonitorService(
            JdbcTemplate jdbcTemplate,
            DriftAnalysisService driftAnalysisService,
            DriftClassificationService driftClassificationService,
            RemoteHeadResolver remoteHeadResolver,
            boolean enabled,
            String cronExpression,
            String timeZone
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.driftAnalysisService = driftAnalysisService;
        this.driftClassificationService = driftClassificationService;
        this.remoteHeadResolver = remoteHeadResolver;
        this.enabled = enabled;
        this.cronExpression = cronExpression;
        this.timeZone = timeZone;
    }

    /**
     * Lịch chạy tự động theo cấu hình drift.monitor.cron (mặc định 00:00 mỗi ngày theo giờ Việt Nam).
     */
    @Scheduled(
            cron = "${drift.monitor.cron:0 0 0 * * *}",
            zone = "${drift.monitor.zone:Asia/Ho_Chi_Minh}"
    )
    public void scheduledCheckAllProjects() {
        if (!enabled) {
            log.debug("Cron theo dõi Doc-Drift đang tắt (drift.monitor.enabled=false).");
            return;
        }
        log.info("Bắt đầu phiên cron kiểm tra commit mới (cron='{}', zone='{}').", cronExpression, timeZone);
        checkAllTrackedProjects();
    }

    /**
     * Quét tất cả các dự án đã sẵn sàng trong kho, kiểm tra nhánh tương ứng có commit mới hay không
     * và phân loại nhãn thay đổi nếu có.
     */
    public MonitorRunSummary checkAllTrackedProjects() {
        if (!running.compareAndSet(false, true)) {
            log.warn("Phiên kiểm tra Doc-Drift định kỳ khác đang chạy, bỏ qua lần kích hoạt trùng.");
            MonitorRunSummary prev = lastSummary.get();
            if (prev != null) {
                return prev;
            }
            Instant now = Instant.now();
            return new MonitorRunSummary(now, now, 0, 0, 0, 0, 0, List.of());
        }

        Instant startedAt = Instant.now();
        List<ProjectCheckResult> results = new ArrayList<>();
        int checkedNewCommits = 0;
        int upToDate = 0;
        int alreadyAlerted = 0;
        int failed = 0;

        try {
            List<TrackedProject> projects = findTrackedProjects();
            log.info("Cron Doc-Drift tìm thấy {} dự án sẵn sàng để kiểm tra.", projects.size());

            for (TrackedProject project : projects) {
                ProjectCheckResult result = checkSingleProject(project);
                results.add(result);
                switch (result.outcome()) {
                    case "UP_TO_DATE" -> upToDate++;
                    case "ALREADY_ALERTED" -> alreadyAlerted++;
                    case "CHECKED" -> checkedNewCommits++;
                    default -> failed++;
                }
            }

            MonitorRunSummary summary = new MonitorRunSummary(
                    startedAt,
                    Instant.now(),
                    projects.size(),
                    checkedNewCommits,
                    upToDate,
                    alreadyAlerted,
                    failed,
                    List.copyOf(results)
            );
            lastSummary.set(summary);
            log.info(
                    "Hoàn tất cron Doc-Drift: total={}, newCommits={}, upToDate={}, alreadyAlerted={}, failed={}",
                    summary.totalProjects(),
                    summary.checkedNewCommits(),
                    summary.upToDate(),
                    summary.alreadyAlerted(),
                    summary.failed()
            );
            return summary;
        } finally {
            running.set(false);
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isRunning() {
        return running.get();
    }

    public String getCronExpression() {
        return cronExpression;
    }

    public String getTimeZone() {
        return timeZone;
    }

    public MonitorRunSummary getLastSummary() {
        return lastSummary.get();
    }

    private ProjectCheckResult checkSingleProject(TrackedProject project) {
        String baseSha = project.latestCommitSha();
        String branch = project.branch();
        try {
            String remoteHeadSha = remoteHeadResolver.resolveHeadSha(project.repoUrl(), branch);
            if (remoteHeadSha == null || remoteHeadSha.isBlank()) {
                log.warn(
                        "Cron Doc-Drift: không tìm thấy nhánh '{}' trên remote của projectId={} ({})",
                        branch, project.projectId(), project.repoUrl()
                );
                return new ProjectCheckResult(
                        project.projectId(),
                        project.name(),
                        branch,
                        baseSha,
                        null,
                        "BRANCH_NOT_FOUND",
                        null,
                        0,
                        "Không tìm thấy nhánh '" + branch + "' trên repository remote."
                );
            }

            if (remoteHeadSha.equalsIgnoreCase(baseSha)) {
                log.debug(
                        "Cron Doc-Drift: projectId={} ({}, branch={}) không có commit mới ({}).",
                        project.projectId(), project.name(), branch, shortSha(baseSha)
                );
                return new ProjectCheckResult(
                        project.projectId(),
                        project.name(),
                        branch,
                        baseSha,
                        remoteHeadSha,
                        "UP_TO_DATE",
                        null,
                        0,
                        "Không có commit mới."
                );
            }

            if (hasExistingAlertsForCommitPair(project.projectId(), baseSha, remoteHeadSha)) {
                log.info(
                        "Cron Doc-Drift: projectId={} ({}, branch={}) đã có cảnh báo cho {} -> {}, bỏ qua.",
                        project.projectId(), project.name(), branch, shortSha(baseSha), shortSha(remoteHeadSha)
                );
                return new ProjectCheckResult(
                        project.projectId(),
                        project.name(),
                        branch,
                        baseSha,
                        remoteHeadSha,
                        "ALREADY_ALERTED",
                        null,
                        0,
                        "Đã kiểm tra và lưu cảnh báo cho cặp commit này trước đó."
                );
            }

            log.info(
                    "Cron Doc-Drift: phát hiện commit mới cho projectId={} ({}, branch={}): {} -> {}",
                    project.projectId(), project.name(), branch, shortSha(baseSha), shortSha(remoteHeadSha)
            );

            DriftResult driftAnalysis = driftAnalysisService.analyzeDrift(
                    project.projectId(),
                    project.repoUrl(),
                    baseSha,
                    remoteHeadSha
            );

            String[] ownerRepo = extractOwnerRepo(project.repoUrl());
            com.example.docsportal.drift.DriftResult classified = driftClassificationService.classifyAndSave(
                    driftAnalysis,
                    ownerRepo[0],
                    ownerRepo[1],
                    branch
            );

            int affectedCount = classified.affectedDocIds() != null ? classified.affectedDocIds().size() : 0;
            String statusLabel = classified.status() != null ? classified.status().name() : "UNKNOWN";

            log.info(
                    "Cron Doc-Drift hoàn tất phân loại projectId={} ({} -> {}): status={}, affectedDocs={}",
                    project.projectId(), shortSha(baseSha), shortSha(remoteHeadSha), statusLabel, affectedCount
            );

            return new ProjectCheckResult(
                    project.projectId(),
                    project.name(),
                    branch,
                    baseSha,
                    remoteHeadSha,
                    "CHECKED",
                    statusLabel,
                    affectedCount,
                    classified.reason()
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.error(
                    "Cron Doc-Drift bị gián đoạn khi kiểm tra projectId={} ({}): {}",
                    project.projectId(), project.name(), ex.getMessage()
            );
            return new ProjectCheckResult(
                    project.projectId(),
                    project.name(),
                    branch,
                    baseSha,
                    null,
                    "FAILED",
                    null,
                    0,
                    "Bị gián đoạn: " + ex.getMessage()
            );
        } catch (Exception ex) {
            log.error(
                    "Cron Doc-Drift lỗi khi kiểm tra projectId={} ({}, branch={}): {}",
                    project.projectId(), project.name(), branch, ex.getMessage(), ex
            );
            return new ProjectCheckResult(
                    project.projectId(),
                    project.name(),
                    branch,
                    baseSha,
                    null,
                    "FAILED",
                    null,
                    0,
                    ex.getMessage()
            );
        }
    }

    private List<TrackedProject> findTrackedProjects() {
        String sql = """
                SELECT id,
                       COALESCE(NULLIF(TRIM(display_name), ''), name) AS project_name,
                       repo_url,
                       COALESCE(NULLIF(TRIM(tracked_branch), ''), NULLIF(TRIM(branch), ''), 'main') AS effective_branch,
                       latest_commit_sha
                FROM projects
                WHERE repo_url IS NOT NULL
                  AND TRIM(repo_url) <> ''
                  AND latest_commit_sha IS NOT NULL
                  AND TRIM(latest_commit_sha) <> ''
                  AND LOWER(status) = 'ready'
                ORDER BY id ASC
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new TrackedProject(
                        rs.getLong("id"),
                        rs.getString("project_name"),
                        rs.getString("repo_url").trim(),
                        rs.getString("effective_branch").trim(),
                        rs.getString("latest_commit_sha").trim()
                )
        );
    }

    private boolean hasExistingAlertsForCommitPair(long projectId, String baseSha, String headSha) {
        Integer count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM drift_alerts
                WHERE project_id = ?
                  AND base_commit_sha = ?
                  AND head_commit_sha = ?
                """,
                Integer.class,
                projectId,
                baseSha,
                headSha
        );
        return count != null && count > 0;
    }

    static String resolveHeadShaViaGit(String repoUrl, String branch) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(
                "git", "ls-remote", repoUrl, "refs/heads/" + branch
        );
        pb.redirectErrorStream(true);
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        }

        if (!process.waitFor(GIT_LS_REMOTE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw GitErrorClassifier.classifyTimeout(repoUrl, null, null);
        }

        if (process.exitValue() != 0) {
            throw GitErrorClassifier.classify(output.toString(), repoUrl, null, null);
        }

        return parseGitLsRemoteOutput(output.toString());
    }

    static String parseGitLsRemoteOutput(String output) {
        if (output == null || output.isBlank()) {
            return null;
        }
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            if (parts.length >= 1 && parts[0].matches("[0-9a-fA-F]{40}")) {
                return parts[0].toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    static String[] extractOwnerRepo(String repoUrl) {
        if (repoUrl == null || repoUrl.isBlank()) {
            return new String[]{null, null};
        }
        String clean = repoUrl.trim();
        if (clean.endsWith(".git")) {
            clean = clean.substring(0, clean.length() - 4);
        }
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        int lastSlash = clean.lastIndexOf('/');
        if (lastSlash <= 0) {
            return new String[]{null, null};
        }
        String repo = clean.substring(lastSlash + 1);
        String prefix = clean.substring(0, lastSlash);
        int prevSlash = prefix.lastIndexOf('/');
        String owner = prevSlash >= 0 ? prefix.substring(prevSlash + 1) : prefix;
        return new String[]{owner.isBlank() ? null : owner, repo.isBlank() ? null : repo};
    }

    private static String shortSha(String sha) {
        if (sha == null) {
            return "";
        }
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }
}
