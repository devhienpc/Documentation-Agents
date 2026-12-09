package com.example.docsportal.ingestion;

import com.example.docsportal.domain.IngestionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;

// Quản lý tìm hoặc tạo bản ghi project theo repo_url trước khi nạp dữ liệu.
@Service
public class ProjectService {

    private final IngestionRepository ingestionRepository;

    public ProjectService(IngestionRepository ingestionRepository) {
        this.ingestionRepository = ingestionRepository;
    }

    @Transactional
    public Long findOrCreateProjectId(String repoUrl, String projectName) {
        if (repoUrl == null || repoUrl.isBlank()) {
            throw new IllegalArgumentException("repoUrl không được để trống");
        }
        String normalizedUrl = repoUrl.trim();

        Long existingId = ingestionRepository.findProjectIdByRepoUrl(normalizedUrl);
        if (existingId != null) {
            return existingId;
        }

        String resolvedName = (projectName != null && !projectName.isBlank())
                ? projectName.trim()
                : extractNameFromUrl(normalizedUrl);

        ingestionRepository.insertProject(normalizedUrl, resolvedName);

        Long createdId = ingestionRepository.findProjectIdByRepoUrl(normalizedUrl);
        if (createdId == null) {
            throw new IllegalStateException("Không thể lấy id project sau khi tạo cho repo_url=" + normalizedUrl);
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