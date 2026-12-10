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
            @JsonProperty("branch") String branch
    ) {
    }
    public record DriftCheckRequest(
            @JsonProperty("base_commit_sha")
            String baseCommitSha,

            @JsonProperty("head_commit_sha")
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

        AnalysisJobService.IngestOutcome outcome = analysisJobService.runAndIngestFull(
                repoUrl,
                projectName,
                branch,
                null
        );
        JobResult r = outcome.result();

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("project_id", outcome.projectId());
        response.put("job_id", r.jobId());
        response.put("status", r.status());
        response.put("commit_sha", r.commitSha());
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
                || request.baseCommitSha().isBlank()
                || request.headCommitSha() == null
                || request.headCommitSha().isBlank()) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "base_commit_sha và head_commit_sha không được để trống"
            );
        }

        String baseCommit = request.baseCommitSha().trim();
        String headCommit = request.headCommitSha().trim();

        if (!baseCommit.matches("[0-9a-fA-F]{40}")
                || !headCommit.matches("[0-9a-fA-F]{40}")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Commit SHA phải gồm 40 ký tự hexadecimal"
            );
        }

        var project = projectQueryRepository
                .findProjectById(projectId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Không tìm thấy projectId=" + projectId
                ));

        DriftAnalysisService.DriftResult result;

        try {
            result = driftAnalysisService.analyzeDrift(
                    projectId,
                    project.repoUrl(),
                    baseCommit.toLowerCase(java.util.Locale.ROOT),
                    headCommit.toLowerCase(java.util.Locale.ROOT)
            );
        } catch (IllegalStateException ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Không thể phân tích drift hoặc thiếu snapshot",
                    ex
            );
        }

        Map<String, Object> response = new LinkedHashMap<>();

        response.put("project_id", result.projectId());
        response.put("base_commit_sha", result.baseCommitSha());
        response.put("head_commit_sha", result.headCommitSha());
        response.put("affected_nodes", result.affectedNodes());
        response.put("affected_doc_ids", result.affectedDocIds());

        return response;
    }
}
