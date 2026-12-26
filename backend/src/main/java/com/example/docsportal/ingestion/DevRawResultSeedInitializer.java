package com.example.docsportal.ingestion;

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

import java.nio.charset.StandardCharsets;

@Component
@Profile("dev")
@Order(2)
public class DevRawResultSeedInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevRawResultSeedInitializer.class);

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final IngestionService ingestionService;
    private final Resource seedResource;
    private final boolean enabled;

    public DevRawResultSeedInitializer(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            IngestionService ingestionService,
            @Value("${app.dev-seed.raw-result-location:classpath:seed/todoappcloud_base_raw_result.json}") Resource seedResource,
            @Value("${app.dev-seed.raw-result-enabled:true}") boolean enabled
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.ingestionService = ingestionService;
        this.seedResource = seedResource;
        this.enabled = enabled;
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
        String status = firstNonBlank(root.path("status").asText(null), "done");

        Long projectId = findOrInsertProject(repoUrl, projectName, branch, commitSha);

        jdbcTemplate.update(
                """
                INSERT INTO analysis_jobs (project_id, job_id, commit_sha, status, raw_result)
                VALUES (?, ?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE
                    raw_result = COALESCE(analysis_jobs.raw_result, VALUES(raw_result)),
                    status = VALUES(status)
                """,
                projectId, jobId, commitSha, status, rawJson
        );

        if ("done".equalsIgnoreCase(status)) {
            jdbcTemplate.update(
                    """
                    UPDATE projects
                    SET branch = COALESCE(NULLIF(branch, ''), ?),
                        tracked_branch = COALESCE(NULLIF(tracked_branch, ''), ?),
                        latest_commit_sha = COALESCE(latest_commit_sha, NULLIF(?, '')),
                        current_commit_sha = COALESCE(current_commit_sha, latest_commit_sha, NULLIF(?, '')),
                        last_job_id = COALESCE(last_job_id, ?),
                        last_analyzed_at = COALESCE(last_analyzed_at, CURRENT_TIMESTAMP),
                        status = 'ready'
                    WHERE id = ?
                    """,
                    branch, branch, commitSha, commitSha, jobId, projectId
            );

            // Nếu project chưa có documents/nodes/calls thì tự chạy ingest từ raw_result
            Integer docCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM documents WHERE project_id = ?",
                    Integer.class,
                    projectId
            );
            if (docCount == null || docCount == 0) {
                JobResult jobResult = objectMapper.treeToValue(root, JobResult.class);
                IngestionService.IngestionStats stats = ingestionService.ingestWithStats(repoUrl, projectName, jobResult, branch);
                log.info("Đã ingest từ seed cho projectId={} ({}): {}", projectId, branch, stats);
            }
        }

        log.info("Đã seed raw_result cho jobId={} (branch={}, commit={})", jobId, branch, commitSha);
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
                "INSERT INTO projects (name, display_name, repo_url, branch, tracked_branch, latest_commit_sha, current_commit_sha, status) VALUES (?, ?, ?, ?, ?, ?, ?, 'ready')",
                name, name, repoUrl, branch, branch, commitSha, commitSha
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