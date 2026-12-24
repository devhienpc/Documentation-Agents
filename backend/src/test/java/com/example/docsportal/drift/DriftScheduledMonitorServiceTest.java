package com.example.docsportal.drift;

import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.drift.DriftScheduledMonitorService.MonitorRunSummary;
import com.example.docsportal.drift.DriftScheduledMonitorService.TrackedProject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DriftScheduledMonitorServiceTest {

    private JdbcTemplate jdbcTemplate;
    private DriftAnalysisService driftAnalysisService;
    private DriftClassificationService driftClassificationService;

    private static final String BASE_SHA = "58629bb3d8713716511c1c59263c3f8c86816474";
    private static final String HEAD_SHA = "3e2795e7c94fc534e7a75f49da1388b5665d894a";

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        driftAnalysisService = mock(DriftAnalysisService.class);
        driftClassificationService = mock(DriftClassificationService.class);
    }

    @Test
    void skipsProjectWhenRemoteHeadMatchesLatestCommit() {
        TrackedProject project = new TrackedProject(
                1L, "TodoAppCloud", "https://github.com/NhuPhuc205/TodoAppCloud", "master", BASE_SHA
        );
        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenReturn(List.of(project));

        DriftScheduledMonitorService service = new DriftScheduledMonitorService(
                jdbcTemplate,
                driftAnalysisService,
                driftClassificationService,
                (url, branch) -> BASE_SHA,
                true,
                "0 0 0 * * *",
                "Asia/Ho_Chi_Minh"
        );

        MonitorRunSummary summary = service.checkAllTrackedProjects();

        assertEquals(1, summary.totalProjects());
        assertEquals(1, summary.upToDate());
        assertEquals(0, summary.checkedNewCommits());
        assertEquals("UP_TO_DATE", summary.results().get(0).outcome());
        verifyNoInteractions(driftAnalysisService, driftClassificationService);
    }

    @Test
    void skipsProjectWhenAlertsAlreadyExistForCommitPair() {
        TrackedProject project = new TrackedProject(
                1L, "TodoAppCloud", "https://github.com/NhuPhuc205/TodoAppCloud", "master", BASE_SHA
        );
        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenReturn(List.of(project));
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), eq(1L), eq(BASE_SHA), eq(HEAD_SHA)))
                .thenReturn(2);

        DriftScheduledMonitorService service = new DriftScheduledMonitorService(
                jdbcTemplate,
                driftAnalysisService,
                driftClassificationService,
                (url, branch) -> HEAD_SHA,
                true,
                "0 0 0 * * *",
                "Asia/Ho_Chi_Minh"
        );

        MonitorRunSummary summary = service.checkAllTrackedProjects();

        assertEquals(1, summary.totalProjects());
        assertEquals(1, summary.alreadyAlerted());
        assertEquals(0, summary.checkedNewCommits());
        assertEquals("ALREADY_ALERTED", summary.results().get(0).outcome());
        verifyNoInteractions(driftAnalysisService, driftClassificationService);
    }

    @Test
    void analyzesAndClassifiesNewCommitOnTrackedBranch() {
        TrackedProject project = new TrackedProject(
                52L, "TodoAppCloud", "https://github.com/NhuPhuc205/TodoAppCloud.git", "master", BASE_SHA
        );
        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenReturn(List.of(project));
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), eq(52L), eq(BASE_SHA), eq(HEAD_SHA)))
                .thenReturn(0);

        DriftAnalysisService.DriftResult analysis = new DriftAnalysisService.DriftResult(
                52L,
                BASE_SHA,
                HEAD_SHA,
                List.of(),
                List.of("doc_fn_server_routes_auth_sign_token"),
                List.of("server/routes/auth.js"),
                "diff --git a/server/routes/auth.js b/server/routes/auth.js"
        );
        when(driftAnalysisService.analyzeDrift(52L, project.repoUrl(), BASE_SHA, HEAD_SHA))
                .thenReturn(analysis);

        DriftResult classified = new DriftResult(
                true,
                DriftStatus.MAJOR_DRIFT,
                List.of("doc_fn_server_routes_auth_sign_token"),
                "Token expiration changed from 7d to 1d",
                "drift_v2",
                "test-model",
                120L,
                500,
                100,
                50,
                false,
                null
        );
        when(driftClassificationService.classifyAndSave(analysis, "NhuPhuc205", "TodoAppCloud", "master"))
                .thenReturn(classified);

        DriftScheduledMonitorService service = new DriftScheduledMonitorService(
                jdbcTemplate,
                driftAnalysisService,
                driftClassificationService,
                (url, branch) -> {
                    assertEquals("master", branch);
                    return HEAD_SHA;
                },
                true,
                "0 0 0 * * *",
                "Asia/Ho_Chi_Minh"
        );

        MonitorRunSummary summary = service.checkAllTrackedProjects();

        assertEquals(1, summary.totalProjects());
        assertEquals(1, summary.checkedNewCommits());
        assertEquals(0, summary.failed());
        assertEquals("CHECKED", summary.results().get(0).outcome());
        assertEquals("MAJOR_DRIFT", summary.results().get(0).driftStatus());
        assertEquals(1, summary.results().get(0).affectedDocsCount());
        assertNotNull(service.getLastSummary());

        verify(driftAnalysisService).analyzeDrift(52L, project.repoUrl(), BASE_SHA, HEAD_SHA);
        verify(driftClassificationService).classifyAndSave(analysis, "NhuPhuc205", "TodoAppCloud", "master");
    }

    @Test
    void continuesCheckingRemainingProjectsWhenOneFails() {
        TrackedProject p1 = new TrackedProject(
                1L, "BrokenRepo", "https://github.com/org/broken", "main", BASE_SHA
        );
        TrackedProject p2 = new TrackedProject(
                2L, "HealthyRepo", "https://github.com/org/healthy", "develop", BASE_SHA
        );
        when(jdbcTemplate.query(anyString(), any(RowMapper.class))).thenReturn(List.of(p1, p2));

        Map<String, String> heads = Map.of("develop", BASE_SHA);

        DriftScheduledMonitorService service = new DriftScheduledMonitorService(
                jdbcTemplate,
                driftAnalysisService,
                driftClassificationService,
                (url, branch) -> {
                    if ("main".equals(branch)) {
                        throw new IllegalStateException("network timeout");
                    }
                    return heads.get(branch);
                },
                true,
                "0 0 0 * * *",
                "Asia/Ho_Chi_Minh"
        );

        MonitorRunSummary summary = service.checkAllTrackedProjects();

        assertEquals(2, summary.totalProjects());
        assertEquals(1, summary.failed());
        assertEquals(1, summary.upToDate());
        assertEquals("FAILED", summary.results().get(0).outcome());
        assertEquals("UP_TO_DATE", summary.results().get(1).outcome());
    }

    @Test
    void parsesGitLsRemoteOutputCorrectly() {
        String output = "3e2795e7c94fc534e7a75f49da1388b5665d894a\trefs/heads/master\n";
        assertEquals(HEAD_SHA, DriftScheduledMonitorService.parseGitLsRemoteOutput(output));
        assertNull(DriftScheduledMonitorService.parseGitLsRemoteOutput(""));
        assertNull(DriftScheduledMonitorService.parseGitLsRemoteOutput("not-a-sha refs/heads/master"));
    }

    @Test
    void extractsOwnerAndRepoFromUrls() {
        assertArrayEquals(
                new String[]{"NhuPhuc205", "TodoAppCloud"},
                DriftScheduledMonitorService.extractOwnerRepo("https://github.com/NhuPhuc205/TodoAppCloud.git")
        );
        assertArrayEquals(
                new String[]{"NhuPhuc205", "TodoAppCloud"},
                DriftScheduledMonitorService.extractOwnerRepo("https://github.com/NhuPhuc205/TodoAppCloud/")
        );
    }
}
