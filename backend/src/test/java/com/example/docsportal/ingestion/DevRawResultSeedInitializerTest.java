package com.example.docsportal.ingestion;

import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.domain.IngestionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DevRawResultSeedInitializerTest {

    private static final String SHA = "58629bb3d8713716511c1c59263c3f8c86816474";
    private static final String JOB = "demo-seed";
    private static final String REPO = "https://github.com/test/demo";
    private static final String RAW = """
            {"job_id":"%s","status":"done","commit_sha":"%s","repo_url":"%s","branch":"main",
             "code_map":[{"node_id":"node-1","name":"login","file_path":"auth.js","start_line":1,"end_line":1,"calls":[]}],
             "documents":[{"doc_id":"doc-1","title":"Auth","path":"auth.md","markdown":"Demo docs",
                           "source_node_ids":["node-1"],"specs":[]}]}
            """.formatted(JOB, SHA, REPO);

    private JdbcTemplate jdbc;
    private IngestionRepository repository;
    private TransactionTemplate transactions;
    private CodeSourceService source;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:dev_seed_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        repository = new IngestionRepository(jdbc);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        source = mock(CodeSourceService.class);
    }

    @Test
    void seedsRawResultAndSourceOnce() throws Exception {
        doAnswer(call -> saveSource(call.getArgument(0), 0))
                .when(source).syncRepository(anyLong(), eq(REPO), eq(SHA));

        initializer(true).run(null);
        long projectId = projectId();

        assertEquals(RAW, repository.findStoredJob(projectId, JOB).orElseThrow().rawResult());
        assertEquals(1, repository.countSourceFiles(projectId, SHA));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM documents WHERE project_id = ?", Integer.class, projectId));

        initializer(true).run(null);

        verify(source, times(1)).syncRepository(projectId, REPO, SHA);
        assertEquals(1, repository.countSourceFiles(projectId, SHA));
    }

    @Test
    void preservesSeedAndRetriesWhenSourceSyncFails() throws Exception {
        doAnswer(call -> saveSource(call.getArgument(0), 1))
                .doAnswer(call -> saveSource(call.getArgument(0), 0))
                .when(source).syncRepository(anyLong(), eq(REPO), eq(SHA));

        initializer(true).run(null);
        long projectId = projectId();

        assertEquals(RAW, repository.findStoredJob(projectId, JOB).orElseThrow().rawResult());
        assertEquals(0, repository.countSourceFiles(projectId, SHA));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM documents WHERE project_id = ?", Integer.class, projectId));

        initializer(true).run(null);

        verify(source, times(2)).syncRepository(projectId, REPO, SHA);
        assertEquals(1, repository.countSourceFiles(projectId, SHA));
    }

    @Test
    void canFillMissingSourceForAnExistingSeed() throws Exception {
        initializer(false).run(null);
        long projectId = projectId();
        verifyNoInteractions(source);
        assertEquals(0, repository.countSourceFiles(projectId, SHA));

        doAnswer(call -> saveSource(call.getArgument(0), 0))
                .when(source).syncRepository(anyLong(), eq(REPO), eq(SHA));
        initializer(true).run(null);

        verify(source).syncRepository(projectId, REPO, SHA);
        assertEquals(1, repository.countSourceFiles(projectId, SHA));
    }

    @Test
    void preservesUpdatedProjectWhenCachingBaseSource() throws Exception {
        initializer(false).run(null);
        long projectId = projectId();
        String headSha = "c37b80797cee775d7b9e490816d10a6cc34663b2";
        jdbc.update("UPDATE projects SET latest_commit_sha = ?, current_commit_sha = ? WHERE id = ?",
                headSha, headSha, projectId);
        jdbc.update("UPDATE documents SET markdown = 'Updated documentation' WHERE project_id = ?", projectId);
        doAnswer(call -> saveSource(call.getArgument(0), 0))
                .when(source).syncRepository(anyLong(), eq(REPO), eq(SHA));

        initializer(true).run(null);

        assertEquals(headSha, jdbc.queryForObject("SELECT current_commit_sha FROM projects WHERE id = ?", String.class, projectId));
        assertEquals("Updated documentation", jdbc.queryForObject("SELECT markdown FROM documents WHERE project_id = ?", String.class, projectId));
        assertEquals(1, repository.countSourceFiles(projectId, SHA));
    }

    private DevRawResultSeedInitializer initializer(boolean syncSource) {
        var mapper = new ObjectMapper();
        var ingestion = new IngestionService(repository, mapper, new ProjectService(repository));
        return new DevRawResultSeedInitializer(jdbc, mapper, ingestion, repository, source, transactions,
                new ByteArrayResource(RAW.getBytes(StandardCharsets.UTF_8)), true, syncSource);
    }

    private long projectId() {
        return repository.findProjectIdByRepoUrlAndBranch(REPO, "main");
    }

    private CodeSourceService.SourceSyncStats saveSource(long projectId, int failures) {
        jdbc.update("""
                INSERT INTO source_files (project_id, commit_sha, file_path, content, total_lines)
                VALUES (?, ?, 'auth.js', 'function login() {}', 1)
                """, projectId, SHA);
        return new CodeSourceService.SourceSyncStats(1 + failures, 1, 0, 0, 0, failures);
    }
}
