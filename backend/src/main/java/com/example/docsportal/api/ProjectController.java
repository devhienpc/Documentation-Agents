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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectQueryRepository projectQueryRepository;
    private final AnalysisJobService analysisJobService;

    public ProjectController(
            ProjectQueryRepository projectQueryRepository,
            AnalysisJobService analysisJobService
    ) {
        this.projectQueryRepository = projectQueryRepository;
        this.analysisJobService = analysisJobService;
    }

    public record AnalyzeUrlRequest(
            @JsonProperty("repo_url") String repoUrl,
            @JsonProperty("branch") String branch
    ) {
    }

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
}
