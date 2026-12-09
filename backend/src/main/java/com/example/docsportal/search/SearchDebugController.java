package com.example.docsportal.search;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Controller kiểm thử module lập chỉ mục và tìm kiếm (gọi qua {@link IndexingService} và {@link SearchFacade}).
 */
@RestController
@RequestMapping("/api/projects/{projectId}")
public class SearchDebugController {

    private final IndexingService indexingService;
    private final SearchFacade searchFacade;
    private final DocumentSource documentSource;

    public SearchDebugController(
            IndexingService indexingService,
            SearchFacade searchFacade,
            DocumentSource documentSource
    ) {
        this.indexingService = indexingService;
        this.searchFacade = searchFacade;
        this.documentSource = documentSource;
    }

    @PostMapping("/index")
    public IndexingService.IndexStats indexProject(
            @PathVariable Long projectId,
            @RequestParam(required = false) String commitSha
    ) {
        String resolvedSha = resolveCommitSha(projectId, commitSha);
        return indexingService.indexProject(projectId, resolvedSha);
    }

    @GetMapping("/search/docs")
    public List<DocHit> searchDocs(
            @PathVariable Long projectId,
            @RequestParam(required = false) String commitSha,
            @RequestParam(value = "q", required = false) String query,
            @RequestParam(defaultValue = "5") int k
    ) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Tham số câu hỏi q không được để trống");
        }
        String resolvedSha = resolveCommitSha(projectId, commitSha);
        return searchFacade.searchDocs(projectId, resolvedSha, query, k);
    }

    @GetMapping("/search/nodes")
    public List<NodeHit> searchNodes(
            @PathVariable Long projectId,
            @RequestParam(required = false) String commitSha,
            @RequestParam(value = "q", required = false) String query,
            @RequestParam(required = false) String filePath,
            @RequestParam(defaultValue = "10") int limit
    ) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Tham số truy vấn q không được để trống");
        }
        String resolvedSha = resolveCommitSha(projectId, commitSha);
        int safeLimit = limit > 0 ? limit : 10;

        List<NodeHit> byName = searchFacade.findNodes(projectId, resolvedSha, query, filePath, safeLimit);
        if (filePath != null && !filePath.isBlank()) {
            return byName;
        }

        List<NodeHit> byFile = searchFacade.findNodesByFile(projectId, resolvedSha, query, safeLimit);
        Map<String, NodeHit> merged = new LinkedHashMap<>();
        for (NodeHit hit : byName) {
            merged.putIfAbsent(hit.node().nodeId(), hit);
        }
        for (NodeHit hit : byFile) {
            if (merged.size() >= safeLimit) {
                break;
            }
            merged.putIfAbsent(hit.node().nodeId(), hit);
        }
        return new ArrayList<>(merged.values()).stream().limit(safeLimit).toList();
    }

    private String resolveCommitSha(Long projectId, String commitSha) {
        if (commitSha != null && !commitSha.isBlank()) {
            return commitSha.trim();
        }
        return documentSource.resolveLatestCommitSha(projectId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Thiếu tham số commitSha và không tìm thấy latest_commit_sha cho projectId=" + projectId));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }
}
