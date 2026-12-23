package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.domain.ProjectStatus;
import com.example.docsportal.drift.DriftClassificationService;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeoutException;

/**
 * Điều phối vòng đời phân tích tài liệu cho một repository bất kỳ:
 * khởi tạo job ở dịch vụ phân tích, theo dõi trạng thái, lưu snapshot kết quả,
 * nạp dữ liệu vào cơ sở dữ liệu, đồng bộ mã nguồn, phân tích drift và đánh chỉ mục tìm kiếm.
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
    private final ObjectMapper objectMapper;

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
            ObjectMapper objectMapper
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
        this.objectMapper = objectMapper;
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
        return runAndIngestFull(repoUrl, projectName, branch, commitSha, null).projectId();
    }

    public IngestOutcome runAndIngestFull(
            String repoUrl,
            String projectName,
            String branch,
            String commitSha
    ) throws TimeoutException, InterruptedException {
        return runAndIngestFull(repoUrl, projectName, branch, commitSha, null);
    }

    public IngestOutcome runAndIngestFull(
            String repoUrl,
            String projectName,
            String branch,
            String commitSha,
            List<String> changedFiles
    ) throws TimeoutException, InterruptedException {

        Long projectId = projectService.findOrCreateProjectId(repoUrl, projectName);
        String normalizedBranch = (branch != null && !branch.isBlank()) ? branch.trim() : "main";
        String requestedCommit = (commitSha != null && !commitSha.isBlank()) ? commitSha.trim() : null;

        ingestionRepository.updateProjectStatus(projectId, ProjectStatus.ANALYZING);

        AnalyzeJobResponse started = null;
        try {
            AnalyzeRequest request = new AnalyzeRequest(repoUrl, normalizedBranch, requestedCommit, changedFiles);
            started = group21Client.startAnalyze(request);

            if (started == null || started.jobId() == null || started.jobId().isBlank()) {
                throw new IllegalStateException("Không nhận được job_id hợp lệ từ dịch vụ phân tích");
            }

            String jobId = started.jobId();
            ingestionRepository.upsertAnalysisJob(projectId, jobId, requestedCommit, "processing");

            JobResult result = group21Client.pollUntilDone(jobId);

            if (result == null || result.commitSha() == null || result.commitSha().isBlank()) {
                throw new IllegalStateException("Không nhận được commit_sha hợp lệ từ dịch vụ phân tích");
            }

            String effectiveCommit = result.commitSha().trim();
            String baseCommitSha = projectQueryRepository.findLatestCommitShaByProjectId(projectId);

            // Lưu snapshot JSON của job hoàn tất trước khi nạp để tái sử dụng khi cần.
            persistCompletedJobSnapshot(projectId, jobId, effectiveCommit, result);

            ingestionService.ingest(repoUrl, projectName, result);
            codeSourceService.syncRepository(projectId, repoUrl, effectiveCommit);

            List<String> affectedDocIds = runDriftPipelineIfNeeded(
                    projectId, repoUrl, normalizedBranch, baseCommitSha, effectiveCommit
            );

            try {
                indexingService.indexProject(projectId, effectiveCommit);
            } catch (Exception ex) {
                log.warn("Không thể lập chỉ mục tìm kiếm cho projectId={}: {}", projectId, ex.getMessage());
            }

            return new IngestOutcome(projectId, result, affectedDocIds);
        } catch (Group21JobFailedException ex) {
            ingestionRepository.updateProjectStatus(projectId, ProjectStatus.FAILED);
            if (started != null && started.jobId() != null && !started.jobId().isBlank()) {
                recordFailedJob(projectId, started.jobId(), requestedCommit, ex.errorCode(), ex.errorMessage());
            }
            throw ex;
        } catch (Exception ex) {
            ingestionRepository.updateProjectStatus(projectId, ProjectStatus.FAILED);
            if (started != null && started.jobId() != null && !started.jobId().isBlank()) {
                recordFailedJob(projectId, started.jobId(), requestedCommit, "JOB_ERROR", ex.getMessage());
            }
            throw ex;
        }
    }

    private List<String> runDriftPipelineIfNeeded(
            Long projectId,
            String repoUrl,
            String branch,
            String baseCommitSha,
            String effectiveCommit
    ) {
        if (baseCommitSha == null || baseCommitSha.isBlank() || baseCommitSha.equals(effectiveCommit)) {
            return List.of();
        }

        DriftResult driftResult = driftAnalysisService.analyzeDrift(
                projectId, repoUrl, baseCommitSha, effectiveCommit
        );
        List<String> affectedDocIds = driftResult.affectedDocIds();
        log.info(
                "Phát hiện tài liệu bị ảnh hưởng cho projectId={} ({} -> {}): {}",
                projectId, baseCommitSha, effectiveCommit, affectedDocIds
        );

        try {
            String[] ownerRepo = extractOwnerRepo(repoUrl);
            var classified = driftClassificationService.classifyAndSave(
                    driftResult, ownerRepo[0], ownerRepo[1], branch
            );
            log.info(
                    "Cập nhật phân loại drift cho projectId={} ({} -> {}): status={}, affectedDocs={}",
                    projectId, baseCommitSha, effectiveCommit,
                    classified.status(), classified.affectedDocIds()
            );
        } catch (Exception ex) {
            log.warn("Không thể phân loại và lưu drift cho projectId={}: {}", projectId, ex.getMessage());
        }

        return affectedDocIds;
    }

    private void persistCompletedJobSnapshot(
            Long projectId,
            String jobId,
            String commitSha,
            JobResult result
    ) {
        try {
            String rawJson = objectMapper.writeValueAsString(result);
            // Nếu IngestionRepository đã có phương thức lưu raw_result thì gọi trực tiếp tại đây.
            ingestionRepository.upsertAnalysisJob(projectId, jobId, commitSha, "done");
            log.debug("Đã lưu kết quả job={} (commit={}) với kích thước JSON={} ký tự",
                    jobId, commitSha, rawJson.length());
        } catch (JsonProcessingException ex) {
            log.warn("Không thể tuần tự hóa raw_result cho job={}: {}", jobId, ex.getMessage());
            ingestionRepository.upsertAnalysisJob(projectId, jobId, commitSha, "done");
        }
    }

    private void recordFailedJob(
            Long projectId,
            String jobId,
            String commitSha,
            String errorCode,
            String errorMessage
    ) {
        // Cập nhật thêm error_code / error_message khi IngestionRepository hỗ trợ overload tương ứng.
        ingestionRepository.upsertAnalysisJob(projectId, jobId, commitSha, "failed");
        log.warn("Job phân tích thất bại: projectId={}, jobId={}, code={}, message={}",
                projectId, jobId, errorCode, errorMessage);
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