
package com.example.docsportal.drift;

import com.example.docsportal.code.CodeSourceService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DriftSourceSyncService {

    private final CodeSourceService codeSourceService;
    private final JdbcTemplate jdbcTemplate;

    public DriftSourceSyncService(
            CodeSourceService codeSourceService,
            JdbcTemplate jdbcTemplate
    ) {
        this.codeSourceService = codeSourceService;
        this.jdbcTemplate = jdbcTemplate;
    }

    public int syncSource(
            long projectId,
            String owner,
            String repo,
            String headSha,
            List<String> changedFiles
    ) {
        if (owner == null
                || !owner.matches("[a-zA-Z0-9-]{1,39}")
                || repo == null
                || !repo.matches("[a-zA-Z0-9_.-]{1,100}")
                || ".".equals(repo)
                || "..".equals(repo)) {
            throw new IllegalArgumentException(
                    "Invalid repository"
            );
        }

        if (headSha == null
                || !headSha.matches("[0-9a-fA-F]{40}")) {
            throw new IllegalArgumentException(
                    "Invalid head SHA"
            );
        }

        if (changedFiles == null
                || changedFiles.isEmpty()
                || changedFiles.stream().anyMatch(
                path -> path == null || path.isBlank()
        )) {
            throw new IllegalArgumentException(
                    "Changed files are required"
            );
        }

        String repoUrl = "https://github.com/"
                + owner + "/" + repo + ".git";

        codeSourceService.syncRepository(
                projectId,
                repoUrl,
                headSha
        );

        Integer totalFiles = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM source_files
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                Integer.class,
                projectId,
                headSha
        );

        if (totalFiles == null || totalFiles == 0) {
            throw new IllegalStateException(
                    "No source files synchronized"
            );
        }

        for (String filePath : changedFiles) {
            Integer count = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM source_files
                    WHERE project_id = ?
                      AND commit_sha = ?
                      AND file_path = ?
                    """,
                    Integer.class,
                    projectId,
                    headSha,
                    filePath
            );

            if (count == null || count != 1) {
                throw new IllegalStateException(
                        "Missing changed source file: " + filePath
                );
            }
        }

        return totalFiles;
    }
}
