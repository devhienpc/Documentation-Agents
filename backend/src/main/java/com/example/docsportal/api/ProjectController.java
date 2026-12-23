package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.ingestion.AnalysisJobService;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import com.example.docsportal.code.DriftAnalysisService;
import org.springframework.web.bind.annotation.PathVariable;
import com.fasterxml.jackson.annotation.JsonAlias;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectQueryRepository projectQueryRepository;
    private final AnalysisJobService analysisJobService;
    private final DriftAnalysisService driftAnalysisService;

    public ProjectController(
            ProjectQueryRepository projectQueryRepository,
            AnalysisJobService analysisJobService,
            DriftAnalysisService driftAnalysisService
    ) {
        this.projectQueryRepository = projectQueryRepository;
        this.analysisJobService = analysisJobService;
        this.driftAnalysisService = driftAnalysisService;
    }

    public record AnalyzeUrlRequest(
            @JsonProperty("repo_url") String repoUrl,
            @JsonProperty("branch") String branch,
            @JsonProperty("commit_sha") String commitSha
    ) {
        public AnalyzeUrlRequest(String repoUrl, String branch) {
            this(repoUrl, branch, null);
        }
    }
    public record DriftCheckRequest(
            @JsonProperty("owner")
            String owner,

            @JsonProperty("repo")
            String repo,

            @JsonProperty("base_sha")
            @JsonAlias("base_commit_sha")
            String baseCommitSha,

            @JsonProperty("case_sha")
            @JsonAlias("head_commit_sha")
            String headCommitSha
    ) {}

    @GetMapping
    public List<ProjectQueryRepository.ProjectRow> getAllProjects() {
        return projectQueryRepository.findAllProjects();
    }

    /**
     * Kích hoạt phân tích repo qua Nhóm 2.1 (hoặc mock-2.1), nạp JSON + mã nguồn gốc vào MySQL và lập chỉ mục Qdrant.
     */
    @PostMapping("/analyze")
    public Map<String, Object> analyzeProject(@RequestBody AnalyzeUrlRequest request)
            throws TimeoutException, InterruptedException {
        if (request == null || request.repoUrl() == null || request.repoUrl().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "repo_url không được để trống");
        }
        String repoUrl = request.repoUrl().trim();
        String branch = (request.branch() != null && !request.branch().isBlank()) ? request.branch().trim() : "main";
        String projectName = extractProjectName(repoUrl);
        String commitSha = request.commitSha() == null || request.commitSha().isBlank()
                ? null : request.commitSha().trim();
        if (commitSha != null && !commitSha.matches("[a-fA-F0-9]{40}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "commit_sha must be a 40-character SHA");
        }

        AnalysisJobService.IngestOutcome outcome = analysisJobService.runAndIngestFull(
                repoUrl,
                projectName,
                branch,
                commitSha
        );
        return analysisResponse(outcome);
    }

    @GetMapping("/{projectId}/analysis-jobs/{jobId}")
    public Map<String, Object> getAnalysisJob(@PathVariable long projectId, @PathVariable String jobId) {
        var job = analysisJobService.findStoredJob(projectId, jobId);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("project_id", projectId);
        response.put("job_id", jobId);
        response.put("commit_sha", job.commitSha());
        response.put("status", job.status());
        response.put("snapshot_available", job.rawResult() != null && !job.rawResult().isBlank());
        if ("failed".equalsIgnoreCase(job.status())) {
            response.put("error", new JobResult.JobError(job.errorCode(), job.errorMessage()));
        }
        if ("done".equalsIgnoreCase(job.status()) && job.rawResult() != null) {
            JobResult result = analysisJobService.readStoredResult(job);
            response.put("progress", result.progress());
            response.put("deduplicated", result.deduplicated());
            response.put("code_map", result.codeMap());
            response.put("documents", result.documents());
        }
        return response;
    }

    @PostMapping("/{projectId}/analysis-jobs/{jobId}/reload")
    public Map<String, Object> reloadAnalysis(@PathVariable long projectId, @PathVariable String jobId) {
        return analysisResponse(analysisJobService.reloadStoredJob(projectId, jobId));
    }

    private Map<String, Object> analysisResponse(AnalysisJobService.IngestOutcome outcome) {
        JobResult r = outcome.result();

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("project_id", outcome.projectId());
        response.put("job_id", r.jobId());
        response.put("status", "done");
        response.put("commit_sha", r.commitSha());
        response.put("progress", r.progress());
        response.put("deduplicated", r.deduplicated());
        response.put("ingestion_stats", outcome.ingestionStats());
        response.put("source_stats", outcome.sourceStats());
        response.put("affected_doc_ids", outcome.affectedDocIds());
        response.put("code_map", r.codeMap());
        response.put("documents", r.documents());
        return response;
    }

    private String extractProjectName(String repoUrl) {
        String cleaned = repoUrl.replaceAll("/+$", "").replaceAll("\\.git$", "");
        int lastSlash = cleaned.lastIndexOf('/');
        if (lastSlash >= 0 && lastSlash < cleaned.length() - 1) {
            return cleaned.substring(lastSlash + 1);
        }
        return "demo-repo";
    }

    @PostMapping("/{id}/drift/check")
    public Map<String, Object> checkDrift(
            @PathVariable("id") long projectId,
            @RequestBody DriftCheckRequest request
    ) {
        if (request == null
                || request.baseCommitSha() == null
                || request.headCommitSha() == null) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "base_sha and case_sha are required"
            );
        }

        String baseSha = request.baseCommitSha()
                .trim()
                .toLowerCase(java.util.Locale.ROOT);

        String caseSha = request.headCommitSha()
                .trim()
                .toLowerCase(java.util.Locale.ROOT);

        if (!baseSha.matches("[0-9a-f]{40}")
                || !caseSha.matches("[0-9a-f]{40}")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Commit SHA must contain 40 hexadecimal characters"
            );
        }

        String owner = request.owner() == null
                ? null : request.owner().trim();

        String repo = request.repo() == null
                ? null : request.repo().trim();

        boolean legacyRequest = owner == null && repo == null;

        if (!legacyRequest &&
                (owner == null || owner.isBlank()
                        || repo == null || repo.isBlank())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "owner and repo must be provided together"
            );
        }

        var project = projectQueryRepository
                .findProjectById(projectId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Project not found: " + projectId
                ));

        DriftAnalysisService.DriftResult result;

        try {
            if (legacyRequest) {
                result = driftAnalysisService.analyzeDrift(
                        projectId,
                        project.repoUrl(),
                        baseSha,
                        caseSha
                );
            } else {
                result = driftAnalysisService.analyzeDrift(
                        projectId,
                        owner,
                        repo,
                        baseSha,
                        caseSha
                );
            }

        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    ex.getMessage(),
                    ex
            );

        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Cannot analyze drift or missing base snapshot",
                    ex
            );
        }

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("project_id", result.projectId());

        response.put("owner", owner);
        response.put("repo", repo);

        response.put("base_sha", result.baseCommitSha());
        response.put("case_sha", result.headCommitSha());

        // Keep backward compatibility
        response.put("base_commit_sha", result.baseCommitSha());
        response.put("head_commit_sha", result.headCommitSha());

        response.put("affected_nodes", result.affectedNodes());
        response.put("affected_doc_ids", result.affectedDocIds());
        response.put("changed_files", result.changedFiles());
        response.put("diff", result.diff());

        return response;
    }
}
