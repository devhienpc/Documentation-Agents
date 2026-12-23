package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.client.Group21ConfigException;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.client.Group21RequestException;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.IngestionRepository.StoredJob;
import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.domain.ProjectStatus;
import com.example.docsportal.drift.DriftClassificationService;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeoutException;

@Service
public class AnalysisJobService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobService.class);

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

    public AnalysisJobService(Group21Client group21Client, IngestionService ingestionService,
                              IngestionRepository ingestionRepository, CodeSourceService codeSourceService,
                              IndexingService indexingService, DriftAnalysisService driftAnalysisService,
                              ProjectQueryRepository projectQueryRepository, ProjectService projectService,
                              DriftClassificationService driftClassificationService, ObjectMapper objectMapper) {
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

    public record IngestOutcome(Long projectId, JobResult result, List<String> affectedDocIds,
                                IngestionService.IngestionStats ingestionStats,
                                CodeSourceService.SourceSyncStats sourceStats) {
        public IngestOutcome(Long projectId, JobResult result, List<String> affectedDocIds) {
            this(projectId, result, affectedDocIds, null, null);
        }
    }

    public Long runAndIngest(String repoUrl, String projectName, String branch, String commitSha)
            throws TimeoutException, InterruptedException {
        return runAndIngestFull(repoUrl, projectName, branch, commitSha).projectId();
    }

    public IngestOutcome runAndIngestFull(String repoUrl, String projectName, String branch, String commitSha)
            throws TimeoutException, InterruptedException {
        return runAndIngestFull(repoUrl, projectName, branch, commitSha, null);
    }

    public IngestOutcome runAndIngestFull(String repoUrl, String projectName, String branch,
                                          String commitSha, List<String> changedFiles)
            throws TimeoutException, InterruptedException {
        String normalizedBranch = branch == null || branch.isBlank() ? "main" : branch.trim();
        String requestedCommit = commitSha == null || commitSha.isBlank() ? null : commitSha.trim();
        Long projectId = projectService.findOrCreateProjectId(repoUrl, projectName, normalizedBranch, null);
        String baseCommitSha = projectQueryRepository.findLatestCommitShaByProjectId(projectId);

        String jobId = null;
        String effectiveCommit = requestedCommit;
        try {
            var started = group21Client.startAnalyze(new AnalyzeRequest(repoUrl, normalizedBranch, requestedCommit, changedFiles));
            if (started == null || started.jobId() == null || started.jobId().isBlank()) {
                throw new Group21RequestException(502, "Group 2.1 returned no job_id");
            }
            var previousJob = ingestionRepository.findStoredJob(projectId, started.jobId());
            if (previousJob.isPresent() && "drift".equals(previousJob.get().kind())) {
                throw new Group21RequestException(409, "Group 2.1 returned a partial drift job for a full analysis");
            }
            ingestionRepository.upsertAnalysisJob(projectId, started.jobId(), requestedCommit, "processing");
            jobId = started.jobId();

            JobResult result = group21Client.pollUntilDone(jobId);
            validateCompletedResult(jobId, requestedCommit, result);
            effectiveCommit = result.commitSha();
            persistCompletedJobSnapshot(projectId, result);

            IngestOutcome outcome = ingestSnapshot(projectId, repoUrl, result, false);
            List<String> affected = runDriftPipelineIfNeeded(projectId, repoUrl, normalizedBranch,
                    baseCommitSha, effectiveCommit);
            return new IngestOutcome(projectId, result, affected, outcome.ingestionStats(), outcome.sourceStats());
        } catch (Exception ex) {
            recordFailure(projectId, jobId, effectiveCommit, ex);
            throw ex;
        }
    }

    public StoredJob findStoredJob(long projectId, String jobId) {
        return ingestionRepository.findStoredJob(projectId, jobId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Analysis job not found"));
    }

    public JobResult readStoredResult(StoredJob job) {
        if (job.rawResult() == null || job.rawResult().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No saved analysis result for this job");
        }
        try {
            JobResult result = objectMapper.readValue(job.rawResult(), JobResult.class).withRawJson(job.rawResult());
            validateCompletedResult(job.jobId(), job.commitSha(), result);
            return result;
        } catch (JsonProcessingException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Saved analysis result is invalid");
        }
    }

    // Replay a complete saved snapshot without making a request to Group 2.1.
    public IngestOutcome reloadStoredJob(long projectId, String jobId) {
        StoredJob job = findStoredJob(projectId, jobId);
        var project = projectQueryRepository.findProjectById(projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Project not found"));
        if ("drift".equals(job.kind())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A partial drift result cannot replace a full project");
        }

        JobResult result = readStoredResult(job);
        if ("legacy".equals(job.kind()) && !matchesExistingFullSnapshot(projectId, result)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot verify that the legacy result is a full snapshot");
        }
        if (project.latestCommitSha() != null && !project.latestCommitSha().equalsIgnoreCase(result.commitSha())
                && !("failed".equalsIgnoreCase(project.status()) && "failed".equalsIgnoreCase(job.status()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Saved snapshot belongs to a different project revision");
        }
        ingestionRepository.updateProjectStatus(projectId, ProjectStatus.ANALYZING);
        try {
            persistCompletedJobSnapshot(projectId, result);
            return ingestSnapshot(projectId, project.repoUrl(), result, true);
        } catch (RuntimeException ex) {
            recordFailure(projectId, jobId, job.commitSha(), ex);
            throw ex;
        }
    }

    private boolean matchesExistingFullSnapshot(long projectId, JobResult result) {
        var savedDocs = new HashSet<>(ingestionRepository.findDocumentIds(projectId));
        var savedNodes = new HashSet<>(ingestionRepository.findNodeIds(projectId));
        return !savedDocs.isEmpty() && !savedNodes.isEmpty()
                && savedDocs.equals(new HashSet<>(result.documents().stream().map(DocumentDto::docId).toList()))
                && savedNodes.equals(new HashSet<>(result.codeMap().stream().map(CodeMapNode::nodeId).toList()));
    }

    private IngestOutcome ingestSnapshot(long projectId, String repoUrl, JobResult result, boolean reuseSource) {
        CodeSourceService.SourceSyncStats sourceStats = null;
        if (!reuseSource || ingestionRepository.countSourceFiles(projectId, result.commitSha()) == 0) {
            sourceStats = codeSourceService.syncRepository(projectId, repoUrl, result.commitSha());
            if (sourceStats.failedFiles() > 0) {
                throw new IllegalStateException("Could not synchronize all readable source files");
            }
        }
        var stats = ingestionService.ingestWithStats(projectId, result);
        log.info("Ingestion complete projectId={} commit={} documents={} nodes={} calls={} unparsed={} specs={}",
                projectId, result.commitSha(), stats.documentsCount(), stats.nodesCount(),
                stats.totalCalls(), stats.unresolvedCalls(), stats.specsCount());

        try {
            indexingService.indexProject(projectId, result.commitSha());
        } catch (RuntimeException ex) {
            log.warn("Search indexing failed for projectId={} ({})", projectId, ex.getClass().getSimpleName());
        }
        return new IngestOutcome(projectId, result, List.of(), stats, sourceStats);
    }

    private void validateCompletedResult(String jobId, String requestedCommit, JobResult result) {
        if (result == null || !Objects.equals(jobId, result.jobId())
                || result.commitSha() == null || !result.commitSha().matches("[a-fA-F0-9]{40}")
                || requestedCommit != null && !requestedCommit.equalsIgnoreCase(result.commitSha())
                || !("done".equalsIgnoreCase(result.status()) || "completed".equalsIgnoreCase(result.status()))) {
            throw new Group21RequestException(502, "Group 2.1 returned an invalid completed job");
        }
    }

    private void persistCompletedJobSnapshot(long projectId, JobResult result) {
        try {
            String rawJson = result.rawJson() != null ? result.rawJson() : objectMapper.writeValueAsString(result);
            ingestionRepository.saveAnalysisResult(projectId, result.jobId(), result.commitSha(), rawJson);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not save analysis result", ex);
        }
    }

    private void recordFailure(long projectId, String jobId, String commitSha, Exception ex) {
        String code = "JOB_ERROR";
        String message = "Project ingestion failed";
        if (ex instanceof Group21JobFailedException failed) {
            code = failed.errorCode();
            message = failed.errorMessage();
        } else if (ex instanceof Group21ConfigException || ex instanceof Group21RequestException) {
            code = ex instanceof Group21ConfigException ? "GROUP21_CONFIG" : "GROUP21_REQUEST";
            message = ex.getMessage();
        } else if (ex instanceof TimeoutException) {
            code = "GROUP21_TIMEOUT";
            message = "Group 2.1 analysis timed out";
        } else if (ex instanceof InterruptedException) {
            code = "JOB_INTERRUPTED";
            message = "Analysis was interrupted";
        }
        ingestionRepository.updateProjectStatus(projectId, ProjectStatus.FAILED);
        if (jobId != null) {
            ingestionRepository.recordFailedAnalysisJob(projectId, jobId, commitSha, code, message);
        }
        log.warn("Project analysis failed projectId={} code={}", projectId, code);
        if (ex instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
    }

    private List<String> runDriftPipelineIfNeeded(long projectId, String repoUrl, String branch,
                                                  String baseCommitSha, String effectiveCommit) {
        if (baseCommitSha == null || baseCommitSha.isBlank() || baseCommitSha.equalsIgnoreCase(effectiveCommit)) {
            return List.of();
        }
        try {
            var result = driftAnalysisService.analyzeDrift(projectId, repoUrl, baseCommitSha, effectiveCommit);
            try {
                String[] parts = extractOwnerRepo(repoUrl);
                driftClassificationService.classifyAndSave(result, parts[0], parts[1], branch);
            } catch (RuntimeException ex) {
                log.warn("Drift classification failed projectId={} ({})", projectId, ex.getClass().getSimpleName());
            }
            return result.affectedDocIds();
        } catch (RuntimeException ex) {
            log.warn("Drift classification failed projectId={} ({})", projectId, ex.getClass().getSimpleName());
            return List.of();
        }
    }

    private static String[] extractOwnerRepo(String repoUrl) {
        String clean = repoUrl.trim().replaceAll("/+$", "").replaceFirst("\\.git$", "");
        int lastSlash = clean.lastIndexOf('/');
        int prevSlash = clean.lastIndexOf('/', lastSlash - 1);
        if (prevSlash < 0 || lastSlash <= prevSlash) {
            return new String[]{null, null};
        }
        return new String[]{clean.substring(prevSlash + 1, lastSlash), clean.substring(lastSlash + 1)};
    }
}
