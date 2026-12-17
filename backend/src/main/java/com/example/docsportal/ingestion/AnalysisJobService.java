
package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.ProjectQueryRepository;
<<<<<<< HEAD
import com.example.docsportal.domain.ProjectStatus;
=======
import com.example.docsportal.domain.IngestionRepository;
>>>>>>> origin/feat/drift-evaluation-and-refresh
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
<<<<<<< HEAD
    private final ProjectService projectService;
=======
    private final IngestionRepository ingestionRepository;
>>>>>>> origin/feat/drift-evaluation-and-refresh

    public AnalysisJobService(
            Group21Client group21Client,
            IngestionService ingestionService,
            IngestionRepository ingestionRepository,
            CodeSourceService codeSourceService,
            IndexingService indexingService,
            DriftAnalysisService driftAnalysisService,
            ProjectQueryRepository projectQueryRepository,
<<<<<<< HEAD
            ProjectService projectService
=======
            IngestionRepository ingestionRepository
>>>>>>> origin/feat/drift-evaluation-and-refresh
    ) {
        this.group21Client = group21Client;
        this.ingestionService = ingestionService;
        this.ingestionRepository = ingestionRepository;
        this.codeSourceService = codeSourceService;
        this.indexingService = indexingService;
        this.driftAnalysisService = driftAnalysisService;
        this.projectQueryRepository = projectQueryRepository;
<<<<<<< HEAD
        this.projectService = projectService;
=======
        this.ingestionRepository = ingestionRepository;
>>>>>>> origin/feat/drift-evaluation-and-refresh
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

        Long projectId = projectService.findOrCreateProjectId(repoUrl, projectName);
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

            Long existingProjectId = projectQueryRepository.findAllProjects()
                    .stream()
                    .filter(p -> repoUrl != null && repoUrl.equals(p.repoUrl()))
                    .map(ProjectQueryRepository.ProjectRow::id)
                    .findFirst()
                    .orElse(null);

            String baseCommitSha = existingProjectId != null
                    ? projectQueryRepository.findLatestCommitShaByProjectId(existingProjectId)
                    : null;

            ingestionService.ingest(repoUrl, projectName, result);

            codeSourceService.syncRepository(projectId, repoUrl, effectiveCommit);

            List<String> affectedDocIds = List.of();
            if (baseCommitSha != null
                    && !baseCommitSha.isBlank()
                    && !baseCommitSha.equals(effectiveCommit)) {
                DriftResult driftResult = driftAnalysisService.analyzeDrift(
                        projectId, repoUrl, baseCommitSha, effectiveCommit
                );
                affectedDocIds = driftResult.affectedDocIds();
                log.info(
                        "Affected docIds cho projectId={} ({} -> {}): {}",
                        projectId, baseCommitSha, effectiveCommit, affectedDocIds
                );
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
}
