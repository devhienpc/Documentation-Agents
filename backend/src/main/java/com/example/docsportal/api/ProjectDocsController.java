package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.dto.ProjectDocsResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/projects")
public class ProjectDocsController {

    private final ProjectQueryRepository projectQueryRepository;

    public ProjectDocsController(ProjectQueryRepository projectQueryRepository) {
        this.projectQueryRepository = projectQueryRepository;
    }

    @GetMapping("/{id}/docs")
    public ProjectDocsResponse getProjectDocsTree(@PathVariable("id") long projectId) {
        List<ProjectQueryRepository.DocSummaryRow> docs = projectQueryRepository.findDocsByProjectId(projectId);

        Map<String, ProjectDocsResponse.TreeNode> folderMap = new LinkedHashMap<>();
        List<ProjectDocsResponse.TreeNode> roots = new ArrayList<>();

        for (ProjectQueryRepository.DocSummaryRow doc : docs) {
            String normalizedPath = normalizePath(doc.path());
            if (normalizedPath.isBlank()) {
                continue;
            }

            String[] parts = normalizedPath.split("/");
            List<ProjectDocsResponse.TreeNode> currentLevel = roots;
            StringBuilder currentFolderPath = new StringBuilder();

            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                boolean isLast = (i == parts.length - 1);

                if (isLast) {
                    currentLevel.add(ProjectDocsResponse.TreeNode.file(
                            part,
                            normalizedPath,
                            doc.id(),
                            doc.docId(),
                            doc.title()
                    ));
                } else {
                    if (currentFolderPath.length() > 0) {
                        currentFolderPath.append("/");
                    }
                    currentFolderPath.append(part);
                    String folderKey = currentFolderPath.toString();

                    ProjectDocsResponse.TreeNode folderNode = folderMap.get(folderKey);
                    if (folderNode == null) {
                        folderNode = ProjectDocsResponse.TreeNode.folder(part, folderKey);
                        folderMap.put(folderKey, folderNode);
                        currentLevel.add(folderNode);
                    }
                    currentLevel = folderNode.getChildren();
                }
            }
        }

        return new ProjectDocsResponse(projectId, docs.size(), roots);
    }

    private String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }
}