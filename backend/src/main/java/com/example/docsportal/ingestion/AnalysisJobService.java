package com.example.docsportal.ingestion;

import com.example.docsportal.api.AlreadyAnalyzingException;
import com.example.docsportal.client.Group21Client;
import com.example.docsportal.client.UpstreamFailure;
import com.example.docsportal.client.UpstreamFailure.Kind;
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
import com.example.docsportal.ingestion.AnalysisRunRepository.Run;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

@Service
public class AnalysisJobService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobService.class);
    private static final TypeReference<List<String>> DOC_IDS = new TypeReference<>() {};

    private final Group21Client group21Client;
    private final IngestionService ingestionService;
    private final IngestionRepository ingestionRepository;
    private final CodeSourceService codeSourceService;
    private final IndexingService indexingService;
    private final DriftAnalysisService driftAnalysisService;
    private final ProjectQueryRepository projectQueryRepository;
    private final DriftClassificationService driftClassificationService;
    private final JdbcTemplate jdbcTemplate;
    private final AnalysisRunRepository runs;
    private final ObjectMapper mapper;
    private final TransactionTemplate transaction;

    public AnalysisJobService(
            Group21Client group21Client,
            IngestionService ingestionService,
            IngestionRepository ingestionRepository,
            CodeSourceService codeSourceService,
            IndexingService indexingService,
            DriftAnalysisService driftAnalysisService,
            ProjectQueryRepository projectQueryRepository,
            DriftClassificationService driftClassificationService,
            JdbcTemplate jdbcTemplate,
            AnalysisRunRepository runs,
            ObjectMapper mapper,
            PlatformTransactionManager transactions
    ) {
        this.group21Client = group21Client;
        this.ingestionService = ingestionService;
        this.ingestionRepository = ingestionRepository;
        this.codeSourceService = codeSourceService;
        this.indexingService = indexingService;
        this.driftAnalysisService = driftAnalysisService;
        this.projectQueryRepository = projectQueryRepository;
        this.driftClassificationService = driftClassificationService;
        this.jdbcTemplate = jdbcTemplate;
        this.runs = runs;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Transactional
    public AnalysisStatus enqueue(String repoUrl, String projectName, String branch) {
        long projectId = runs.lockProject(repoUrl, branch, projectName);
        runs.findActive(projectId).ifPresent(active -> {
            var progress = new AlreadyAnalyzingException.Progress(active.status(), active.stage(),
                    active.progressPercent(), active.message(), active.currentElapsedSeconds(), active.updatedAt());
            throw new AlreadyAnalyzingException(projectId, active.jobId(), progress);
        });

        String jobId = UUID.randomUUID().toString();
        runs.enqueue(projectId, jobId);
        ingestionRepository.updateProjectDisplayName(projectId, projectName);
        ingestionRepository.updateProjectStatus(projectId, ProjectStatus.ANALYZING);
        return status(projectId, jobId);
    }

    public AnalysisStatus status(long projectId, String jobId) {
        Run run = runs.find(projectId, jobId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy yêu cầu phân tích"));
        AnalysisStatus.Result result = null;
        if ("done".equals(run.status()) && run.rawResult() != null) {
            try {
                JobResult upstream = mapper.readValue(run.rawResult(), JobResult.class);
                List<String> affected = run.affectedDocIds() == null
                        ? List.of() : mapper.readValue(run.affectedDocIds(), DOC_IDS);
                result = new AnalysisStatus.Result(upstream.commitSha(), affected, upstream.codeMap(), upstream.documents());
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Không đọc được kết quả phân tích đã lưu", ex);
            }
        }
        return new AnalysisStatus(run.projectId(), run.jobId(), run.status(), run.stage(), run.progressPercent(),
                run.message(), run.currentElapsedSeconds(), run.updatedAt(), run.errorCode(), run.errorMessage(), result);
    }

    void process(Run run) {
        try {
            execute(run);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }

            String code = ex instanceof UpstreamFailure failure ? failure.code() : "INTERNAL_ERROR";
            String message = ex instanceof UpstreamFailure failure
                    ? failure.publicMessage() : "Đã xảy ra lỗi khi phân tích";
            log.error("Phân tích thất bại projectId={} jobId={} code={}", run.projectId(), run.jobId(), code, ex);
            transaction.executeWithoutResult(tx -> {
                ingestionRepository.updateProjectStatus(run.projectId(), ProjectStatus.FAILED);
                runs.finish(run, AnalysisProgress.FAILED, message, code);
            });
        }
    }

    private void execute(Run run) throws JsonProcessingException, InterruptedException {
        checkInterrupted();
        JobResult result = run.rawResult() == null
                ? fetchUpstream(run) : mapper.readValue(run.rawResult(), JobResult.class);

        boolean resumeIndexing = AnalysisProgress.INDEXING.stage.equals(run.stage());
        if (!resumeIndexing && (run.rawResult() == null || AnalysisProgress.SOURCE.stage.equals(run.stage()))) {
            SourceOutcome source = syncAndCheckDrift(run, result.commitSha());
            checkInterrupted();
            String affected = mapper.writeValueAsString(source.affectedDocIds());
            transaction.executeWithoutResult(tx -> {
                runs.rememberAffectedDocs(run, affected);
                if (source.skipIngestion()) {
                    complete(run, source.message());
                } else {
                    runs.progress(run, AnalysisProgress.INGESTION, AnalysisProgress.INGESTION.percent);
                }
            });
            if (source.skipIngestion()) {
                return;
            }
        }

        checkInterrupted();
        if (!resumeIndexing) {
            transaction.executeWithoutResult(tx -> {
                ingestionService.ingestAnalysis(run.projectId(), run.jobId(), result);
                String trackedBranch = findTrackedBranch(run.projectId());
                if (trackedBranch == null || trackedBranch.isBlank()) {
                    updateTrackedBranch(run.projectId(), run.branch());
                }
                runs.progress(run, AnalysisProgress.INDEXING, AnalysisProgress.INDEXING.percent);
            });
        }

        checkInterrupted();
        IndexingService.IndexStats index = indexingService.indexProject(run.projectId(), result.commitSha(),
                (processed, total) -> {
                    int percent = total == 0 ? 95 : 95 + Math.min(4, (int) (5L * processed / total));
                    runs.progress(run, AnalysisProgress.INDEXING, percent,
                            "Đã xử lý " + processed + "/" + total + " chunk");
                });
        checkInterrupted();
        if (index == null || !index.failedDocs().isEmpty()) {
            throw new IllegalStateException("Lập chỉ mục chưa hoàn tất cho một số tài liệu");
        }
        transaction.executeWithoutResult(tx -> complete(run, AnalysisProgress.COMPLETED.message));
    }

    private JobResult fetchUpstream(Run run) throws InterruptedException, JsonProcessingException {
        runs.progress(run, AnalysisProgress.GROUP21, AnalysisProgress.GROUP21.percent);
        String upstreamId = run.upstreamJobId();
        if (upstreamId == null) {
            AnalyzeJobResponse started = group21Client.startAnalyze(new AnalyzeRequest(run.repoUrl(), run.branch(), null));
            if (started == null || started.jobId() == null || started.jobId().isBlank()) {
                throw new UpstreamFailure(Kind.GROUP21_UNAVAILABLE, "Không nhận được job_id hợp lệ từ 2.1", null);
            }
            upstreamId = started.jobId();
            runs.rememberUpstream(run, upstreamId);
        }

        JobResult result;
        try {
            result = group21Client.pollUntilDone(upstreamId, update ->
                    runs.progress(run, AnalysisProgress.GROUP21, upstreamPercent(update.progress())));
        } catch (TimeoutException ex) {
            throw new UpstreamFailure(Kind.GROUP21_TIMEOUT, "Hết thời gian chờ phân tích", ex);
        }
        if (result == null || result.commitSha() == null || result.commitSha().isBlank()) {
            throw new UpstreamFailure(Kind.GROUP21_UNAVAILABLE, "Không nhận được commit_sha hợp lệ từ 2.1", null);
        }
        if (result.jobId() != null && !upstreamId.equals(result.jobId())) {
            throw new UpstreamFailure(Kind.GROUP21_UNAVAILABLE, "Nhóm 2.1 trả kết quả của job khác", null);
        }
        runs.saveUpstreamResult(run, result.commitSha(), mapper.writeValueAsString(result));
        return result;
    }

    static int upstreamPercent(Object progress) {
        Object percent = progress instanceof Map<?, ?> fields ? fields.get("percent") : progress;
        if (percent instanceof Number number && Double.isFinite(number.doubleValue())) {
            double bounded = Math.max(0, Math.min(100, number.doubleValue()));
            return AnalysisProgress.GROUP21.percent
                    + (int) (bounded * (AnalysisProgress.SOURCE.percent - AnalysisProgress.GROUP21.percent) / 100);
        }
        return AnalysisProgress.GROUP21.percent;
    }

    private void complete(Run run, String message) {
        ingestionRepository.updateProjectStatus(run.projectId(), ProjectStatus.READY);
        runs.finish(run, AnalysisProgress.COMPLETED, message, null);
    }

    private static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Worker phân tích đã dừng");
        }
    }

    private record SourceOutcome(List<String> affectedDocIds, boolean skipIngestion, String message) {}

    private SourceOutcome syncAndCheckDrift(Run run, String effectiveCommit) throws InterruptedException {
        long projectId = run.projectId();
        String repoUrl = run.repoUrl();
        String effectiveBranch = run.branch();
        String baseCommitSha = projectQueryRepository.findLatestCommitShaByProjectId(projectId);
        String trackedBranch = findTrackedBranch(projectId);
        boolean isSecondaryBranch = baseCommitSha != null
                && !baseCommitSha.isBlank()
                && trackedBranch != null
                && !trackedBranch.isBlank()
                && !trackedBranch.equals(effectiveBranch);

        // Đồng bộ git/source_files của commit mới trước để git diff có đủ cả base và head
        codeSourceService.syncRepository(projectId, repoUrl, effectiveCommit);
        checkInterrupted();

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
            return new SourceOutcome(affectedDocIds, true, "Đã phân tích nhánh phụ");
        }
        if (majorDriftPendingReview) {
            return new SourceOutcome(affectedDocIds, true, "Đã phân tích. Thay đổi lớn đang chờ duyệt.");
        }
        return new SourceOutcome(affectedDocIds, false, null);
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
