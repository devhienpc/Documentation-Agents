package com.example.docsportal.ingestion;

import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;

@Component
@Profile("dev")
@Order(2)
public class DevRawResultSeedInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevRawResultSeedInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final IngestionService ingestionService;
    private final IngestionRepository ingestionRepository;
    private final CodeSourceService codeSourceService;
    private final TransactionTemplate transactions;
    private final Resource seedResource;
    private final boolean enabled;
    private final boolean sourceSyncEnabled;

    public DevRawResultSeedInitializer(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            IngestionService ingestionService,
            IngestionRepository ingestionRepository,
            CodeSourceService codeSourceService,
            TransactionTemplate transactions,
            @Value("${app.dev-seed.raw-result-location:classpath:seed/todoappcloud_base_raw_result.json}") Resource seedResource,
            @Value("${app.dev-seed.raw-result-enabled:true}") boolean enabled,
            @Value("${app.dev-seed.source-sync-enabled:true}") boolean sourceSyncEnabled
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.ingestionService = ingestionService;
        this.ingestionRepository = ingestionRepository;
        this.codeSourceService = codeSourceService;
        this.transactions = transactions;
        this.seedResource = seedResource;
        this.enabled = enabled;
        this.sourceSyncEnabled = sourceSyncEnabled;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!enabled || !seedResource.exists()) {
            return;
        }

        String rawJson = seedResource.getContentAsString(StandardCharsets.UTF_8);
        JsonNode root = objectMapper.readTree(rawJson);

        String jobId = root.path("job_id").asText(null);
        if (jobId == null || jobId.isBlank()) {
            log.warn("Bỏ qua seed raw_result vì thiếu job_id trong {}", seedResource.getFilename());
            return;
        }

        String repoUrl = firstNonBlank(
                root.path("repo_url").asText(null),
                root.path("repository_url").asText(null),
                "https://github.com/NhuPhuc205/TodoAppCloud"
        );
        String projectName = firstNonBlank(
                root.path("project_name").asText(null),
                extractRepoName(repoUrl)
        );
        String branch = firstNonBlank(
                root.path("branch").asText(null),
                root.path("default_branch").asText(null),
                "master"
        );
        String commitSha = firstNonBlank(
                root.path("commit_sha").asText(null),
                "58629bb3d8713716511c1c59263c3f8c86816474"
        );
        String reportedStatus = firstNonBlank(root.path("status").asText(null), "done");
        String status = "completed".equalsIgnoreCase(reportedStatus) || "done".equalsIgnoreCase(reportedStatus)
                ? "done" : reportedStatus;
        JobResult jobResult = "done".equals(status) ? objectMapper.treeToValue(root, JobResult.class) : null;

        // Commit the bundled result first so the demo data remains available if Git is offline.
        Long projectId = transactions.execute(tx -> seedSnapshot(jobId, repoUrl, projectName,
                branch, commitSha, status, rawJson, jobResult));

        if (sourceSyncEnabled && projectId != null && jobResult != null) {
            syncSourceIfMissing(projectId, commitSha);
        }
    }

    private Long seedSnapshot(String jobId, String repoUrl, String projectName, String branch,
                              String commitSha, String status, String rawJson, JobResult jobResult) {

        var existingSeed = jdbcTemplate.queryForList("""
                SELECT project_id FROM analysis_jobs
                WHERE job_id = ? AND commit_sha = ? AND raw_result IS NOT NULL
                ORDER BY id LIMIT 1
                """, Long.class, jobId, commitSha);
        Long projectId = existingSeed.isEmpty() ? findOrInsertProject(repoUrl, projectName, branch, commitSha)
                : existingSeed.getFirst();

        jdbcTemplate.update(
                """
                INSERT INTO analysis_jobs (project_id, job_id, commit_sha, status, raw_result, job_kind)
                VALUES (?, ?, ?, ?, ?, 'full')
                ON DUPLICATE KEY UPDATE
                    raw_result = COALESCE(analysis_jobs.raw_result, VALUES(raw_result)),
                    job_kind = 'full'
                """,
                projectId, jobId, commitSha, status, rawJson
        );

        if ("done".equalsIgnoreCase(status)) {
            String currentCommit = jdbcTemplate.queryForObject(
                    "SELECT latest_commit_sha FROM projects WHERE id = ?", String.class, projectId);
            if (currentCommit != null && !currentCommit.equalsIgnoreCase(commitSha)) {
                // The base source can still be cached without replacing the active revision.
                return projectId;
            }
            jdbcTemplate.update(
                    """
                    UPDATE projects
                    SET branch = COALESCE(NULLIF(branch, ''), ?),
                        latest_commit_sha = COALESCE(latest_commit_sha, NULLIF(?, '')),
                        current_commit_sha = COALESCE(current_commit_sha, latest_commit_sha, NULLIF(?, '')),
                        last_job_id = COALESCE(last_job_id, ?),
                        last_analyzed_at = COALESCE(last_analyzed_at, CURRENT_TIMESTAMP),
                        status = 'ready'
                    WHERE id = ?
                      AND (latest_commit_sha IS NULL OR latest_commit_sha = ?)
                    """,
                    branch, commitSha, commitSha, jobId, projectId, commitSha
            );

            // Nếu project chưa có documents/nodes/calls thì tự chạy ingest từ raw_result
            Integer docCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM documents WHERE project_id = ?",
                    Integer.class,
                    projectId
            );
            if (docCount == null || docCount == 0) {
                IngestionService.IngestionStats stats = ingestionService.ingestWithStats(projectId, jobResult);
                log.info("Đã ingest từ seed cho projectId={} ({}): {}", projectId, branch, stats);
            }
        }

        log.info("Đã seed raw_result cho jobId={} (branch={}, commit={})", jobId, branch, commitSha);
        return projectId;
    }

    private void syncSourceIfMissing(Long projectId, String commitSha) {
        try {
            transactions.executeWithoutResult(tx -> {
                String repoUrl = jdbcTemplate.queryForObject(
                        "SELECT repo_url FROM projects WHERE id = ? FOR UPDATE", String.class, projectId);
                if (ingestionRepository.countSourceFiles(projectId, commitSha) > 0) {
                    return;
                }

                var stats = codeSourceService.syncRepository(projectId, repoUrl, commitSha);
                if (stats.failedFiles() > 0) {
                    throw new IllegalStateException("Could not synchronize all readable seed source files");
                }
                log.info("Dev seed source synchronized projectId={} commit={} saved={}",
                        projectId, commitSha, stats.savedFiles());
            });
        } catch (RuntimeException ex) {
            log.warn("Dev seed source sync failed for projectId={} commit={} ({}). Will retry on next startup.",
                    projectId, commitSha, ex.getClass().getSimpleName());
        }
    }

    private Long findOrInsertProject(String repoUrl, String name, String branch, String commitSha) {
        var ids = jdbcTemplate.queryForList(
                "SELECT id FROM projects WHERE repo_url = ? AND branch = ? LIMIT 1",
                Long.class,
                repoUrl,
                branch
        );
        if (!ids.isEmpty()) {
            return ids.get(0);
        }
        jdbcTemplate.update(
                "INSERT INTO projects (name, display_name, repo_url, branch, latest_commit_sha, current_commit_sha, status) VALUES (?, ?, ?, ?, ?, ?, 'ready')",
                name, name, repoUrl, branch, commitSha, commitSha
        );
        return jdbcTemplate.queryForObject(
                "SELECT id FROM projects WHERE repo_url = ? AND branch = ? LIMIT 1",
                Long.class,
                repoUrl,
                branch
        );
    }

    private String extractRepoName(String repoUrl) {
        String cleaned = repoUrl.endsWith(".git") ? repoUrl.substring(0, repoUrl.length() - 4) : repoUrl;
        int idx = cleaned.lastIndexOf('/');
        return idx >= 0 ? cleaned.substring(idx + 1) : cleaned;
    }

    private String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isBlank()) {
                return c.trim();
            }
        }
        return null;
    }
}
