
package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.domain.ProjectStatus;
import com.example.docsportal.drift.DriftClassificationService;
import com.example.docsportal.drift.DriftStatus;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeoutException;

/**
 * Điều phối gọi mock/service 2.1, polling job, nạp kết quả vào MySQL,
 * đồng bộ source_files và lập chỉ mục Qdrant.
 */
@Service
public class AnalysisJobService {

    private static final Logger log =
            LoggerFactory.getLogger(AnalysisJobService.class);

    private final Group21Client group21Client;
    private final IngestionService ingestionService;
    private final IngestionRepository ingestionRepository;
    private final CodeSourceService codeSourceService;
    private final IndexingService indexingService;
    private final DriftAnalysisService driftAnalysisService;
    private final ProjectQueryRepository projectQueryRepository;
    private final ProjectService projectService;
    private final DriftClassificationService driftClassificationService;
    private final JdbcTemplate jdbcTemplate;

    public AnalysisJobService(
            Group21Client group21Client,
            IngestionService ingestionService,
            IngestionRepository ingestionRepository,
            CodeSourceService codeSourceService,
            IndexingService indexingService,
            DriftAnalysisService driftAnalysisService,
            ProjectQueryRepository projectQueryRepository,
            ProjectService projectService,
            DriftClassificationService driftClassificationService,
            JdbcTemplate jdbcTemplate
    ) {
        this.group21Client = group21Client;
        this.ingestionService = ingestionService;
        this.ingestionRepository = ingestionRepository;
        this.codeSourceService = codeSourceService;
        this.indexingService = indexingService;
        this.driftAnalysisService = driftAnalysisService;
        this.projectQueryRepository = projectQueryRepository;
        this.projectService = projectService;
        this.driftClassificationService = driftClassificationService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public record IngestOutcome(
            Long projectId,
            JobResult result,
            List<String> affectedDocIds
    ) {
    }

    public Long runAndIngest(
            String repoUrl,
            String projectName,
            String branch,
            String commitSha
    ) throws TimeoutException, InterruptedException {

        return runAndIngestFull(
                repoUrl,
                projectName,
                branch,
                commitSha
        ).projectId();
    }
    public IngestOutcome runAndIngestFull(
            String repoUrl,
            String projectName,
            String branch,
            String commitSha
    ) throws TimeoutException, InterruptedException {

        String effectiveBranch = (branch != null && !branch.isBlank()) ? branch.trim() : "main";
        Long projectId = projectService.findOrCreateProjectId(repoUrl, projectName, effectiveBranch, null);
        ingestionRepository.updateProjectStatus(projectId, ProjectStatus.ANALYZING);

        AnalyzeJobResponse started = null;
        try {
            started = group21Client.startAnalyze(
                    new AnalyzeRequest(repoUrl, branch, commitSha)
            );

            if (started == null
                    || started.jobId() == null
                    || started.jobId().isBlank()) {
                throw new IllegalStateException("Không nhận được job_id hợp lệ từ 2.1");
            }

            JobResult result = group21Client.pollUntilDone(started.jobId());

            if (result == null
                    || result.commitSha() == null
                    || result.commitSha().isBlank()) {
                throw new IllegalStateException("Không nhận được commit_sha hợp lệ từ 2.1");
            }

            String effectiveCommit = result.commitSha();

            String baseCommitSha = projectQueryRepository.findLatestCommitShaByProjectId(projectId);
            String trackedBranch = findTrackedBranch(projectId);
            boolean isSecondaryBranch = baseCommitSha != null
                    && !baseCommitSha.isBlank()
                    && trackedBranch != null
                    && !trackedBranch.isBlank()
                    && !trackedBranch.equals(effectiveBranch);

            // Đồng bộ git/source_files của commit mới trước để git diff có đủ cả base và head
            codeSourceService.syncRepository(projectId, repoUrl, effectiveCommit);

            // Chạy so sánh và phân loại Doc-Drift TRƯỚC khi ghi đè documents/code_map_nodes sang commit mới
            List<String> affectedDocIds = List.of();
            boolean majorDriftPendingReview = false;
            if (baseCommitSha != null
                    && !baseCommitSha.isBlank()
                    && !baseCommitSha.equals(effectiveCommit)) {
                try {
                    DriftResult driftResult = driftAnalysisService.analyzeDrift(
                            projectId, repoUrl, baseCommitSha, effectiveCommit
                    );
                    affectedDocIds = driftResult.affectedDocIds();
                    log.info(
                            "Affected docIds cho projectId={} ({} -> {}, branch={}): {} (changedFiles={})",
                            projectId, baseCommitSha, effectiveCommit, effectiveBranch,
                            affectedDocIds, driftResult.changedFiles().size()
                    );
                    String[] ownerRepo = extractOwnerRepo(repoUrl);
                    var classified = driftClassificationService.classifyAndSave(
                            driftResult, ownerRepo[0], ownerRepo[1], effectiveBranch
                    );
                    log.info(
                            "Doc-Drift phân loại cho projectId={} ({} -> {}): status={}, affectedDocs={}, reason={}",
                            projectId, baseCommitSha, effectiveCommit,
                            classified.status(), classified.affectedDocIds(), classified.reason()
                    );
                    if (classified.status() == DriftStatus.MAJOR_DRIFT) {
                        majorDriftPendingReview = true;
                        affectedDocIds = classified.affectedDocIds();
                    }
                } catch (Exception ex) {
                    log.error(
                            "Không thể phân loại/lưu Doc-Drift tự động cho projectId={} ({} -> {}): {}",
                            projectId, baseCommitSha, effectiveCommit, ex.getMessage(), ex
                    );
                }
            }

            if (isSecondaryBranch) {
                // Nhánh phụ (khác tracked_branch): chỉ so sánh & tạo cảnh báo drift, KHÔNG ghi đè tài liệu nhánh chính
                ingestionRepository.updateProjectStatus(projectId, ProjectStatus.READY);
                log.info(
                        "Nhánh phụ '{}' khác tracked_branch '{}' cho projectId={}: giữ nguyên tài liệu nhánh chính ({}), không ghi đè.",
                        effectiveBranch, trackedBranch, projectId, baseCommitSha
                );
                return new IngestOutcome(projectId, result, affectedDocIds);
            }

            if (majorDriftPendingReview) {
                // Giữ nguyên tài liệu và latest_commit_sha của commit cũ để người dùng xem cảnh báo tại /drift rồi bấm Cập nhật
                ingestionRepository.updateProjectStatus(projectId, ProjectStatus.READY);
                log.info(
                        "Phát hiện MAJOR_DRIFT cho projectId={} ({} -> {}): giữ nguyên tài liệu gốc, chờ duyệt tại /drift (affectedDocs={}).",
                        projectId, baseCommitSha, effectiveCommit, affectedDocIds
                );
                return new IngestOutcome(projectId, result, affectedDocIds);
            }

            ingestionService.ingestWithStats(repoUrl, projectName, result, effectiveBranch);
            if (trackedBranch == null || trackedBranch.isBlank()) {
                updateTrackedBranch(projectId, effectiveBranch);
            }

            try {
                indexingService.indexProject(projectId, effectiveCommit);
            } catch (Exception ex) {
                log.warn(
                        "Không thể lập chỉ mục Qdrant cho projectId={}: {}",
                        projectId, ex.getMessage()
                );
            }

            return new IngestOutcome(projectId, result, affectedDocIds);
        } catch (Exception ex) {
            ingestionRepository.updateProjectStatus(projectId, ProjectStatus.FAILED);
            if (started != null && started.jobId() != null && !started.jobId().isBlank()) {
                ingestionRepository.upsertAnalysisJob(projectId, started.jobId(), commitSha, "failed");
            }
            throw ex;
        }
    }

    private String findTrackedBranch(Long projectId) {
        List<String> rows = jdbcTemplate.query(
                "SELECT tracked_branch FROM projects WHERE id = ?",
                (rs, rowNum) -> rs.getString("tracked_branch"),
                projectId
        );
        return rows.stream().filter(s -> s != null && !s.isBlank()).findFirst().orElse(null);
    }

    private void updateTrackedBranch(Long projectId, String branch) {
        jdbcTemplate.update(
                "UPDATE projects SET tracked_branch = ? WHERE id = ?",
                branch,
                projectId
        );
    }

    private static String[] extractOwnerRepo(String repoUrl) {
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
}
