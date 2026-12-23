package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:analysis_persistence_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "security.bootstrap-admin.enabled=false"
})
@ActiveProfiles("test")
class AnalysisJobPersistenceIntegrationTest {

    private static final String SHA = "c37b80797cee775d7b9e490816d10a6cc34663b2";
    private static final String JOB = "cached-job";
    private static final String RAW = """
            {"job_id":"cached-job","status":"done","commit_sha":"%s","deduplicated":true,
             "new_field":"keep in raw result","code_map":[
                 {"node_id":"node-1","name":"login","file_path":"auth.js","start_line":1,"end_line":3,"calls":[]}
             ],"documents":[
                 {"doc_id":"doc-1","title":"Auth","path":"auth.md","markdown":"New documentation",
                  "mermaid_diagram":null,"source_node_ids":["node-1"],"specs":[]}
             ]}
            """.formatted(SHA);

    @Autowired
    private AnalysisJobService service;

    @Autowired
    private IngestionRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @MockitoBean
    private Group21Client group21;

    @MockitoBean
    private CodeSourceService source;

    @MockitoBean
    private IndexingService indexing;

    private String repoUrl;

    @BeforeEach
    void setUp() throws Exception {
        repoUrl = "https://github.com/test/" + UUID.randomUUID();
        clearInvocations(group21);
        when(group21.startAnalyze(any())).thenReturn(new AnalyzeJobResponse(JOB, "processing", true));
        when(group21.pollUntilDone(JOB)).thenReturn(mapper.readValue(RAW, JobResult.class).withRawJson(RAW));
        when(source.syncRepository(anyLong(), eq(repoUrl), eq(SHA)))
                .thenReturn(new CodeSourceService.SourceSyncStats(3, 1, 0, 1, 1, 0));
    }

    @Test
    void persistsExactJsonAndReloadsWithoutCallingGroup21() throws Exception {
        var outcome = service.runAndIngestFull(repoUrl, "test project", "feature/test", SHA);
        long projectId = outcome.projectId();
        var stored = repository.findStoredJob(projectId, JOB).orElseThrow();

        assertEquals(RAW, stored.rawResult());
        assertEquals("done", stored.status());
        assertEquals("full", stored.kind());
        assertEquals(1, outcome.ingestionStats().documentsCount());
        assertEquals(1, outcome.ingestionStats().nodesCount());
        assertEquals(1, outcome.sourceStats().binaryFiles());
        assertEquals("feature/test", jdbc.queryForObject("SELECT branch FROM projects WHERE id = ?", String.class, projectId));

        clearInvocations(group21);
        var reloaded = service.reloadStoredJob(projectId, JOB);

        assertEquals(SHA, reloaded.result().commitSha());
        assertEquals(RAW, repository.findStoredJob(projectId, JOB).orElseThrow().rawResult());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM documents WHERE project_id = ?", Integer.class, projectId));
        verifyNoInteractions(group21);
    }

    @Test
    void storesFailureDetailsAndClearsThemWhenRetried() throws Exception {
        when(group21.pollUntilDone(JOB)).thenThrow(new Group21JobFailedException(JOB, "REPO_NOT_FOUND", "Repository not found"));

        assertThrows(Group21JobFailedException.class,
                () -> service.runAndIngestFull(repoUrl, "test project", "main", SHA));
        long projectId = repository.findProjectIdByRepoUrlAndBranch(repoUrl, "main");
        var failed = repository.findStoredJob(projectId, JOB).orElseThrow();
        assertEquals("failed", failed.status());
        assertEquals("REPO_NOT_FOUND", failed.errorCode());
        assertEquals("Repository not found", failed.errorMessage());
        verifyNoInteractions(source);

        doReturn(mapper.readValue(RAW, JobResult.class).withRawJson(RAW)).when(group21).pollUntilDone(JOB);
        service.runAndIngestFull(repoUrl, "test project", "main", SHA);

        var completed = repository.findStoredJob(projectId, JOB).orElseThrow();
        assertEquals("done", completed.status());
        assertNull(completed.errorCode());
        assertNull(completed.errorMessage());
        assertEquals(RAW, completed.rawResult());
    }

    @Test
    void deduplicatedJobCanBeStoredSeparatelyForDifferentBranches() throws Exception {
        long first = service.runAndIngestFull(repoUrl, "test project", "main", SHA).projectId();
        long second = service.runAndIngestFull(repoUrl, "test project", "feature", SHA).projectId();

        assertNotEquals(first, second);
        assertEquals(RAW, repository.findStoredJob(first, JOB).orElseThrow().rawResult());
        assertEquals(RAW, repository.findStoredJob(second, JOB).orElseThrow().rawResult());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM documents WHERE project_id = ?", Integer.class, second));
    }

    @Test
    void refusesToReloadPartialDriftResultAsFullAnalysis() throws Exception {
        long projectId = service.runAndIngestFull(repoUrl, "test project", "main", SHA).projectId();
        jdbc.update("UPDATE analysis_jobs SET job_kind = 'drift' WHERE project_id = ? AND job_id = ?", projectId, JOB);

        assertThrows(ResponseStatusException.class, () -> service.reloadStoredJob(projectId, JOB));
    }

    @Test
    void canReplayRawResultAfterLocalSourceSyncFailure() throws Exception {
        doThrow(new IllegalStateException("Git download failed"))
                .doReturn(new CodeSourceService.SourceSyncStats(1, 1, 0, 0, 0, 0))
                .when(source).syncRepository(anyLong(), eq(repoUrl), eq(SHA));

        assertThrows(IllegalStateException.class,
                () -> service.runAndIngestFull(repoUrl, "test project", "main", SHA));
        long projectId = repository.findProjectIdByRepoUrlAndBranch(repoUrl, "main");
        var failed = repository.findStoredJob(projectId, JOB).orElseThrow();
        assertEquals("failed", failed.status());
        assertEquals(RAW, failed.rawResult());

        clearInvocations(group21);
        service.reloadStoredJob(projectId, JOB);

        assertEquals("done", repository.findStoredJob(projectId, JOB).orElseThrow().status());
        assertEquals(SHA, jdbc.queryForObject("SELECT current_commit_sha FROM projects WHERE id = ?", String.class, projectId));
        verifyNoInteractions(group21);
    }
}
