package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocDetailResponse;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.search.DocumentSource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/docs")
public class DocController {

    private final ProjectQueryRepository projectQueryRepository;
    private final DocumentSource documentSource;
    private final ObjectMapper objectMapper;

    public DocController(
            ProjectQueryRepository projectQueryRepository,
            DocumentSource documentSource,
            ObjectMapper objectMapper
    ) {
        this.projectQueryRepository = projectQueryRepository;
        this.documentSource = documentSource;
        this.objectMapper = objectMapper;
    }

    /**
     * Trả toàn bộ gói tài liệu và code_map của dự án hiện hành (hoặc theo {@code projectId})
     * theo đúng hình dạng {@code JobResultData} để trang {@code /docs} không bị lỗi 404 khi chuyển tab hoặc F5.
     */
    @GetMapping
    public Map<String, Object> getLatestProjectDocsBundle(
            @RequestParam(value = "projectId", required = false) Long projectId
    ) {
        Optional<ProjectQueryRepository.ProjectRow> projectOpt = (projectId != null && projectId > 0)
                ? projectQueryRepository.findProjectById(projectId)
                : projectQueryRepository.findLatestProjectWithDocs();

        if (projectOpt.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("project_id", null);
            empty.put("job_id", "");
            empty.put("status", "empty");
            empty.put("commit_sha", "");
            empty.put("code_map", List.of());
            empty.put("documents", List.of());
            return empty;
        }

        ProjectQueryRepository.ProjectRow project = projectOpt.get();
        String commitSha = project.latestCommitSha() != null ? project.latestCommitSha().trim() : "";

        List<DocumentDto> documents = List.of();
        List<CodeMapNode> codeMap = List.of();
        if (!commitSha.isBlank()) {
            documents = documentSource.loadDocuments(project.id(), commitSha);
            codeMap = documentSource.loadNodes(project.id(), commitSha);
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("project_id", project.id());
        response.put("repo_url", project.repoUrl());
        response.put("job_id", project.lastJobId() != null ? project.lastJobId() : "");
        response.put("status", documents.isEmpty() ? project.status() : "done");
        response.put("commit_sha", commitSha);
        response.put("code_map", codeMap);
        response.put("documents", documents);
        return response;
    }

    @GetMapping("/{docId}")
    public DocDetailResponse getDocById(@PathVariable("docId") long docId) {
        ProjectQueryRepository.DocDetailRow doc = projectQueryRepository.findDocById(docId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Document not found: " + docId
                ));

        List<DocDetailResponse.SpecItem> specs = projectQueryRepository.findSpecsByDocumentId(doc.id())
                .stream()
                .map(s -> new DocDetailResponse.SpecItem(s.id(), s.specKey(), s.specValue()))
                .toList();

        JsonNode parsedNodeIds = parseSourceNodeIds(doc.sourceNodeIdsJson());

        return new DocDetailResponse(
                doc.id(),
                doc.projectId(),
                doc.docId(),
                doc.title(),
                doc.path(),
                doc.markdown(),
                doc.mermaidDiagram(),
                parsedNodeIds,
                specs
        );
    }

    private JsonNode parseSourceNodeIds(String rawJson) {
        ArrayNode emptyArray = objectMapper.createArrayNode();
        if (rawJson == null || rawJson.isBlank()) {
            return emptyArray;
        }
        try {
            return objectMapper.readTree(rawJson);
        } catch (Exception ex) {
            return emptyArray;
        }
    }
}
