package com.example.docsportal.ingestion;

import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.ProjectStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;

@Service
public class ProjectService {

    private final IngestionRepository ingestionRepository;

    public ProjectService(IngestionRepository ingestionRepository) {
        this.ingestionRepository = ingestionRepository;
    }

    @Transactional
    public Long findOrCreateProjectId(String repoUrl, String projectName) {
        return findOrCreateProjectId(repoUrl, projectName, "main", null);
    }

    @Transactional
    public Long findOrCreateProjectId(
            String repoUrl,
            String projectName,
            String branch,
            Long createdBy
    ) {
        if (repoUrl == null || repoUrl.isBlank()) {
            throw new IllegalArgumentException("repoUrl không được để trống");
        }
        String normalizedUrl = repoUrl.trim();
        String normalizedBranch = (branch != null && !branch.isBlank()) ? branch.trim() : "main";
        String resolvedName = (projectName != null && !projectName.isBlank())
                ? projectName.trim()
                : extractNameFromUrl(normalizedUrl);

        Long existingId = ingestionRepository.findProjectIdByRepoUrlAndBranch(normalizedUrl, normalizedBranch);
        if (existingId != null) {
            if (projectName != null && !projectName.isBlank()) {
                ingestionRepository.updateProjectDisplayName(existingId, resolvedName);
            }
            ingestionRepository.updateProjectStatus(existingId, ProjectStatus.ANALYZING);
            return existingId;
        }

        ingestionRepository.insertProject(normalizedUrl, resolvedName, normalizedBranch, createdBy);

        Long createdId = ingestionRepository.findProjectIdByRepoUrlAndBranch(normalizedUrl, normalizedBranch);
        if (createdId == null) {
            throw new IllegalStateException(
                    "Không thể lấy id project sau khi tạo cho repo_url=" + normalizedUrl + ", branch=" + normalizedBranch
            );
        }
        return createdId;
    }

    private String extractNameFromUrl(String repoUrl) {
        try {
            String path = URI.create(repoUrl).getPath();
            if (path == null || path.isBlank()) {
                return repoUrl;
            }
            String clean = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            int slashIdx = clean.lastIndexOf('/');
            String lastSegment = slashIdx >= 0 ? clean.substring(slashIdx + 1) : clean;
            return lastSegment.endsWith(".git")
                    ? lastSegment.substring(0, lastSegment.length() - 4)
                    : lastSegment;
        } catch (Exception ex) {
            return repoUrl;
        }
    }
}