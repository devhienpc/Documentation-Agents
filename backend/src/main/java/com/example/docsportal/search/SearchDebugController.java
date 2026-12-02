package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * CONTROLLER TẠM ĐỂ KIỂM THỬ module lập chỉ mục và tìm kiếm (tuần 1).
 * TODO: Chuyển hoặc hợp nhất vào REST API chính thức ở package api khi tích hợp frontend.
 */
@RestController
@RequestMapping("/api/projects/{projectId}")
public class SearchDebugController {

    private static final String DEFAULT_COMMIT_SHA = "a1b2c3d4e5f678901234567890abcdef12345678";

    private final IndexingService indexingService;
    private final DocSearchService docSearchService;
    private final NodeSearchService nodeSearchService;

    public SearchDebugController(
            IndexingService indexingService,
            DocSearchService docSearchService,
            NodeSearchService nodeSearchService
    ) {
        this.indexingService = indexingService;
        this.docSearchService = docSearchService;
        this.nodeSearchService = nodeSearchService;
    }

    @PostMapping("/index")
    public IndexingService.IndexStats indexProject(
            @PathVariable Long projectId,
            @RequestParam(defaultValue = DEFAULT_COMMIT_SHA) String commitSha
    ) {
        return indexingService.indexProject(projectId, commitSha);
    }

    @GetMapping("/search/docs")
    public List<DocSearchService.DocSearchResult> searchDocs(
            @PathVariable Long projectId,
            @RequestParam(defaultValue = DEFAULT_COMMIT_SHA) String commitSha,
            @RequestParam("q") String query,
            @RequestParam(defaultValue = "5") int k
    ) {
        return docSearchService.timTrongTaiLieu(projectId, commitSha, query, k);
    }

    @GetMapping("/search/nodes")
    public Map<String, Object> searchNodes(
            @PathVariable Long projectId,
            @RequestParam(defaultValue = DEFAULT_COMMIT_SHA) String commitSha,
            @RequestParam("q") String query,
            @RequestParam(required = false) String filePath,
            @RequestParam(defaultValue = "10") int limit
    ) {
        List<CodeMapNode> nodes = nodeSearchService.findNodes(projectId, commitSha, query, filePath, limit);
        List<NodeSearchService.FileMatch> files = nodeSearchService.findFiles(projectId, commitSha, query, limit);
        return Map.of(
                "query", query,
                "nodes", nodes,
                "files", files
        );
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
    }
}
