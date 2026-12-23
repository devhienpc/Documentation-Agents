package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftUpdateRepository;
import com.example.docsportal.domain.DriftUpdateRepository.UpdateJob;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DriftRefreshServiceTest {

    private static final String BASE = "58629bb3d8713716511c1c59263c3f8c86816474";
    private static final String HEAD = "c37b80797cee775d7b9e490816d10a6cc34663b2";
    private static final String JOB = "drift-job";
    private static final String DOC = "doc-auth";
    private static final String FILE = "src/auth.js";

    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private DriftUpdateRepository repository;
    private DriftUpdateService updateService;
    private IndexingService indexing;
    private DriftSourceSyncService source;
    private DriftSnapshotService snapshots;
    private DriftRefreshService service;

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        repository = new DriftUpdateRepository(jdbc);
        updateService = mock(DriftUpdateService.class);
        source = mock(DriftSourceSyncService.class);
        snapshots = mock(DriftSnapshotService.class);
        var ingestion = mock(DriftIncrementalIngestionService.class);
        indexing = mock(IndexingService.class);
        service = new DriftRefreshService(jdbc, new ObjectMapper(), repository, updateService,
                source, snapshots, ingestion, indexing, transactions);

        jdbc.update("UPDATE projects SET latest_commit_sha = ?, current_commit_sha = ?, is_stale = 1 WHERE id = 1",
                BASE, BASE);
        jdbc.update("""
                INSERT INTO documents (project_id, doc_id, title, path, markdown, is_stale, stale_reason)
                VALUES (1, ?, 'Auth', 'auth.md', 'old', 1, 'drift')
                """, DOC);
        jdbc.update("""
                INSERT INTO drift_alerts (id, project_id, alert_code, doc_id, title, base_commit_sha,
                    head_commit_sha, source_owner, source_repo, source_branch, changed_files)
                VALUES (100, 1, 'TEST', ?, 'Auth drift', ?, ?, 'fork-owner', 'fork-repo', 'case-branch',
                    JSON '["src/auth.js"]')
                """, DOC, BASE, HEAD);
        jdbc.update("""
                INSERT INTO source_files (project_id, commit_sha, file_path, content, total_lines)
                VALUES (1, ?, ?, 'old', 1)
                """, BASE, FILE);

        when(updateService.startUpdate("fork-owner", "fork-repo", "case-branch", HEAD, List.of(FILE)))
                .thenReturn(JOB);
        when(updateService.awaitUpdate(JOB, HEAD, List.of(DOC))).thenAnswer(invocation -> {
            assertEquals("processing", jobStatus());
            assertEquals("UPDATING", alertStatus());
            return new JobResult(JOB, "done", HEAD, null, false, null, List.of(), List.of());
        });
        when(source.syncSource(eq(1L), eq("fork-owner"), eq("fork-repo"), eq(HEAD), anyList())).thenAnswer(invocation -> {
            jdbc.update("""
                    INSERT INTO source_files (project_id, commit_sha, file_path, content, total_lines)
                    VALUES (1, ?, ?, 'new', 1)
                    """, HEAD, FILE);
            return 1;
        });
        when(snapshots.copyUnchangedStructure(1L, BASE, HEAD))
                .thenReturn(new DriftSnapshotService.SnapshotResult(1, 1));
        doAnswer(invocation -> {
            jdbc.update("UPDATE documents SET markdown = 'new' WHERE project_id = 1 AND doc_id = ?", DOC);
            return null;
        }).when(ingestion).updateDocument(eq(1L), eq(BASE), eq(HEAD), eq(DOC), any());
        when(indexing.indexProject(1L, HEAD)).thenReturn(
                new IndexingService.IndexStats(1, 1, 1, 1, 0, 0, 0, 0, 10, 20, List.of()));
    }

    @Test
    void completesUpdateAndClearsStaleFlags() throws Exception {
        assertEquals("RESOLVED", service.refresh(1L, 100L).get("status"));
        assertCompleted();
    }

    @Test
    void rollsBackUpdateAndReopensAlertWhenIndexingFails() {
        when(indexing.indexProject(1L, HEAD)).thenThrow(new IllegalStateException("index failed"));

        assertThrows(IllegalStateException.class, () -> service.refresh(1L, 100L));

        assertEquals("failed", jobStatus());
        assertEquals("OPEN", alertStatus());
        assertEquals(BASE, currentSha());
        assertEquals("old", jdbc.queryForObject("SELECT markdown FROM documents WHERE doc_id = ?", String.class, DOC));
        assertEquals(1, jdbc.queryForObject("SELECT is_stale FROM documents WHERE doc_id = ?", Integer.class, DOC));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM source_files WHERE commit_sha = ?", Integer.class, HEAD));
    }

    @Test
    void recoversPersistedJobWithoutStartingAnother() {
        transactions.executeWithoutResult(tx -> repository.startJob(new UpdateJob(1L, JOB, HEAD), List.of(100L)));

        service.recoverProcessingJobs();

        verify(updateService, never()).startUpdate(anyString(), anyString(), anyString(), anyString(), anyList());
        assertCompleted();
    }

    @Test
    void defaultsMissingChangedFilesToEmptyAndReopensOnPollingFailure() throws Exception {
        jdbc.update("UPDATE drift_alerts SET changed_files = NULL WHERE id = 100");
        when(updateService.startUpdate("fork-owner", "fork-repo", "case-branch", HEAD, List.of())).thenReturn(JOB);
        doThrow(new IllegalStateException("upstream failed")).when(updateService).awaitUpdate(JOB, HEAD, List.of(DOC));

        assertThrows(IllegalStateException.class, () -> service.refresh(1L, 100L));

        verify(updateService).startUpdate("fork-owner", "fork-repo", "case-branch", HEAD, List.of());
        assertEquals("failed", jobStatus());
        assertEquals("OPEN", alertStatus());
        assertEquals(BASE, currentSha());
    }

    @Test
    void completesUpdateWithDefaultChangedFiles() throws Exception {
        jdbc.update("UPDATE drift_alerts SET changed_files = NULL WHERE id = 100");
        when(updateService.startUpdate("fork-owner", "fork-repo", "case-branch", HEAD, List.of())).thenReturn(JOB);

        service.refresh(1L, 100L);

        verify(updateService).startUpdate("fork-owner", "fork-repo", "case-branch", HEAD, List.of());
        verify(source).syncSource(1L, "fork-owner", "fork-repo", HEAD, List.of());
        verify(snapshots).validateUnchangedStructure(eq(1L), eq(BASE), eq(DOC), eq(List.of(FILE)), any());
        assertCompleted();
    }

    @Test
    void resolvesAllAlertsForTheSameCase() throws Exception {
        jdbc.update("""
                INSERT INTO documents (project_id, doc_id, title, path, markdown, is_stale, stale_reason)
                VALUES (1, 'doc-task', 'Task', 'task.md', 'old', 1, 'drift')
                """);
        jdbc.update("""
                INSERT INTO drift_alerts (id, project_id, alert_code, doc_id, title, base_commit_sha,
                    head_commit_sha, source_owner, source_repo, source_branch, changed_files)
                VALUES (101, 1, 'TEST-2', 'doc-task', 'Task drift', ?, ?, 'fork-owner', 'fork-repo', 'case-branch',
                    JSON '["src/auth.js"]')
                """, BASE, HEAD);
        when(updateService.awaitUpdate(JOB, HEAD, List.of(DOC, "doc-task")))
                .thenReturn(new JobResult(JOB, "done", HEAD, null, false, null, List.of(), List.of()));
        when(indexing.indexProject(1L, HEAD)).thenReturn(
                new IndexingService.IndexStats(2, 2, 2, 2, 0, 0, 0, 0, 10, 20, List.of()));

        assertEquals(2, service.refresh(1L, 101L).get("resolved_alerts"));

        assertCompleted();
        assertEquals("RESOLVED", jdbc.queryForObject("SELECT status FROM drift_alerts WHERE id = 101", String.class));
        assertEquals(0, jdbc.queryForObject("SELECT is_stale FROM documents WHERE doc_id = 'doc-task'", Integer.class));
    }

    @Test
    void retriesFailedJobWhenGroup21ReturnsTheSameJobId() throws Exception {
        doThrow(new IllegalStateException("upstream failed"))
                .doReturn(new JobResult(JOB, "done", HEAD, null, false, null, List.of(), List.of()))
                .when(updateService).awaitUpdate(JOB, HEAD, List.of(DOC));

        assertThrows(IllegalStateException.class, () -> service.refresh(1L, 100L));
        assertEquals("failed", jobStatus());
        assertEquals("OPEN", alertStatus());

        service.refresh(1L, 100L);

        assertCompleted();
        assertNull(jdbc.queryForObject("SELECT error_code FROM analysis_jobs WHERE job_id = ?", String.class, JOB));
    }

    private void assertCompleted() {
        assertEquals("done", jobStatus());
        assertEquals("RESOLVED", alertStatus());
        assertEquals(HEAD, currentSha());
        assertEquals(HEAD, jdbc.queryForObject("SELECT latest_commit_sha FROM projects WHERE id = 1", String.class));
        assertEquals("new", jdbc.queryForObject("SELECT markdown FROM documents WHERE doc_id = ?", String.class, DOC));
        assertEquals(0, jdbc.queryForObject("SELECT is_stale FROM documents WHERE doc_id = ?", Integer.class, DOC));
        assertEquals(0, jdbc.queryForObject("SELECT is_stale FROM projects WHERE id = 1", Integer.class));
        assertNull(jdbc.queryForObject("SELECT stale_reason FROM documents WHERE doc_id = ?", String.class, DOC));
    }

    private String jobStatus() {
        return jdbc.queryForObject("SELECT status FROM analysis_jobs WHERE job_id = ?", String.class, JOB);
    }

    private String alertStatus() {
        return jdbc.queryForObject("SELECT status FROM drift_alerts WHERE id = 100", String.class);
    }

    private String currentSha() {
        return jdbc.queryForObject("SELECT current_commit_sha FROM projects WHERE id = 1", String.class);
    }
}
