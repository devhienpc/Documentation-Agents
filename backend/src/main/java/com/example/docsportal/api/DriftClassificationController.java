
package com.example.docsportal.api;

import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.drift.DriftClassificationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/projects/{projectId}/drift")
public class DriftClassificationController {

    private final DriftAnalysisService analysisService;
    private final DriftClassificationService classificationService;
    private final ProjectQueryRepository projectRepository;

    public DriftClassificationController(
            DriftAnalysisService analysisService,
            DriftClassificationService classificationService,
            ProjectQueryRepository projectRepository
    ) {
        this.analysisService = analysisService;
        this.classificationService = classificationService;
        this.projectRepository = projectRepository;
    }

    public record ClassifyRequest(
            String owner,
            String repo,
            String branch,

            @JsonProperty("base_sha")
            String baseSha,

            @JsonProperty("case_sha")
            String caseSha
    ) {}

    @PostMapping("/classify")
    public Map<String, Object> classify(
            @PathVariable long projectId,
            @RequestBody ClassifyRequest request
    ) {
        var project = projectRepository
                .findProjectById(projectId)
                .orElseThrow(() ->
                        new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Project not found"
                        )
                );

        if (request == null
                || request.owner() == null
                || request.repo() == null
                || request.branch() == null
                || request.branch().isBlank()
                || request.baseSha() == null
                || request.caseSha() == null
                || !request.baseSha().matches("[0-9a-fA-F]{40}")
                || !request.caseSha().matches("[0-9a-fA-F]{40}")) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid classification request"
            );
        }

        if (!request.baseSha().equalsIgnoreCase(
                project.latestCommitSha()
        )) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Project does not match base commit"
            );
        }

        try {
            var analysis = analysisService.analyzeDrift(
                    projectId,
                    request.owner(),
                    request.repo(),
                    request.baseSha(),
                    request.caseSha()
            );

            var result = classificationService.classifyAndSave(
                    analysis,
                    request.owner(),
                    request.repo(),
                    request.branch()
            );

            Map<String, Object> response =
                    new LinkedHashMap<>();

            response.put("project_id", projectId);
            response.put("base_sha", analysis.baseCommitSha());
            response.put("case_sha", analysis.headCommitSha());
            response.put("changed_files", analysis.changedFiles());
            response.put("affected_nodes", analysis.affectedNodes());
            response.put(
                    "mapped_doc_ids",
                    analysis.affectedDocIds()
            );

            response.put("valid", result.valid());
            response.put(
                    "drift_status",
                    result.status().jsonValue()
            );
            response.put(
                    "affected_doc_ids",
                    result.affectedDocIds()
            );

            response.put("reason", result.reason());
            response.put("model", result.model());
            response.put("latency_ms", result.latencyMs());
            response.put("prefiltered", result.prefiltered());

            return response;

        } catch (IllegalArgumentException ex) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    ex.getMessage(),
                    ex
            );

        } catch (IllegalStateException ex) {

            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    ex.getMessage(),
                    ex
            );
        }
    }
}
