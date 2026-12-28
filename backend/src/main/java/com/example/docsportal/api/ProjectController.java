package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.ingestion.AnalysisJobService;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.DriftDiffException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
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
            @JsonProperty("branch") String branch
    ) {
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
    public Map<String, Object> analyzeProject(@RequestBody AnalyzeUrlRequest request) {
        if (request == null || request.repoUrl() == null || request.repoUrl().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "repo_url không được để trống");
        }
        String repoUrl = request.repoUrl().trim();
        String branch = (request.branch() != null && !request.branch().isBlank()) ? request.branch().trim() : "main";
        String projectName = extractProjectName(repoUrl);

        AnalysisJobService.IngestOutcome outcome;
        try {
            outcome = analysisJobService.runAndIngestFull(
                    repoUrl,
                    projectName,
                    branch,
                    null
            );
        } catch (TimeoutException ex) {
            throw new ResponseStatusException(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "Dịch vụ phân tích Nhóm 2.1 mất quá nhiều thời gian phản hồi. Vui lòng thử lại."
            );
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Tiến trình phân tích bị gián đoạn."
            );
        } catch (RestClientResponseException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Dịch vụ Nhóm 2.1 trả về lỗi HTTP " + ex.getStatusCode().value() + ": " + ex.getStatusText()
            );
        }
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

    @ExceptionHandler(DriftDiffException.class)
    public ResponseEntity<Map<String, Object>> handleDriftDiffException(DriftDiffException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error_code", ex.getErrorCode());
        body.put("error", ex.getMessage());
        body.put("message", ex.getMessage());
        return ResponseEntity.status(ex.getHttpStatus()).body(body);
    }
}
