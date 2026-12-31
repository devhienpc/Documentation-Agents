package com.example.docsportal.ingestion;

import com.example.docsportal.api.AlreadyAnalyzingException;
import com.example.docsportal.api.ApiExceptionHandler;
import com.example.docsportal.api.ProjectController;
import com.example.docsportal.api.RequestIdFilter;
import com.example.docsportal.client.Group21Client;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:analysis_runs_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=false",
        "spring.sql.init.mode=always",
        "security.bootstrap-admin.enabled=false",
        "app.analysis.worker-enabled=false",
        "drift.monitor.enabled=false"
})
@ActiveProfiles("test")
class AnalysisRunIntegrationTest {

    private static final String COMMIT = "58629bb3d8713716511c1c59263c3f8c86816474";

    @Autowired private AnalysisJobService analysis;
    @Autowired private AnalysisJobWorker worker;
    @Autowired private AnalysisRunRepository runs;
    @Autowired private ProjectController controller;
    @Autowired private ObjectMapper mapper;
    @Autowired private PlatformTransactionManager transactions;
    @MockitoBean private Group21Client upstream;
    @MockitoBean private CodeSourceService sources;
    @MockitoBean private IndexingService indexing;

    @Test
    void postQueuesAndGetReadsTheSameJobThroughCompletion() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new ApiExceptionHandler())
                .addFilters(new RequestIdFilter())
                .build();
        String body = mapper.writeValueAsString(Map.of("repo_url", repo()));
        var accepted = mvc.perform(post("/api/projects/analyze").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("queued"))
                .andExpect(jsonPath("$.progress_percent").value(0))
                .andReturn().getResponse();
        AnalysisStatus queued = mapper.readValue(accepted.getContentAsByteArray(), AnalysisStatus.class);
        String location = "/api/projects/" + queued.projectId() + "/analysis";
        assertEquals(location + "?job_id=" + queued.jobId(), accepted.getHeader("Location"));

        mvc.perform(post("/api/projects/analyze").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_ANALYZING"))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.path").value("/api/projects/analyze"))
                .andExpect(jsonPath("$.details.project_id").value((int) queued.projectId()))
                .andExpect(jsonPath("$.details.job_id").value(queued.jobId()))
                .andExpect(jsonPath("$.details.progress.status").value("queued"))
                .andExpect(jsonPath("$.details.progress.stage").value("queued"))
                .andExpect(jsonPath("$.details.progress.progress_percent").value(0))
                .andExpect(jsonPath("$.details.retry_after_seconds").doesNotExist());
        mvc.perform(post("/api/projects/analyze").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.details.field_errors[0].field").value("repo_url"));
        mvc.perform(get(location).param("job_id", queued.jobId()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.job_id").value(queued.jobId()));

        String upstreamId = "upstream-" + queued.jobId();
        when(upstream.startAnalyze(any())).thenReturn(new AnalyzeJobResponse(upstreamId, "processing", false));
        when(upstream.pollUntilDone(eq(upstreamId), any())).thenAnswer(invocation -> {
            Consumer<JobResult> progress = invocation.getArgument(1);
            progress.accept(new JobResult(upstreamId, "processing", null, Map.of("percent", 50),
                    false, null, null, null));
            assertEquals(35, analysis.status(queued.projectId(), queued.jobId()).progressPercent());
            for (int attempt = 0; attempt < 2; attempt++) {
                mvc.perform(get(location).param("job_id", queued.jobId()))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("processing"))
                        .andExpect(jsonPath("$.job_id").value(queued.jobId()))
                        .andExpect(jsonPath("$.progress_percent").value(35));
            }
            progress.accept(new JobResult(upstreamId, "processing", null, 10, false, null, null, null));
            assertEquals(35, analysis.status(queued.projectId(), queued.jobId()).progressPercent());
            return new JobResult(upstreamId, "done", COMMIT, 100, false, null, List.of(), List.of());
        });
        when(indexing.indexProject(eq(queued.projectId()), eq(COMMIT), any())).thenAnswer(invocation -> {
            AnalysisStatus current = analysis.status(queued.projectId(), queued.jobId());
            assertEquals("indexing", current.stage());
            assertEquals(95, current.progressPercent());
            IndexingService.ChunkProgress progress = invocation.getArgument(2);
            progress.update(40, 120);
            mvc.perform(post("/api/projects/analyze").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.details.job_id").value(queued.jobId()))
                    .andExpect(jsonPath("$.details.progress.status").value("processing"))
                    .andExpect(jsonPath("$.details.progress.stage").value("indexing"))
                    .andExpect(jsonPath("$.details.progress.progress_percent").value(96))
                    .andExpect(jsonPath("$.details.progress.message").value("Đã xử lý 40/120 chunk"))
                    .andExpect(jsonPath("$.details.progress.elapsed_seconds").isNumber())
                    .andExpect(jsonPath("$.details.progress.updated_at").isString());
            assertEquals(96, analysis.status(queued.projectId(), queued.jobId()).progressPercent());
            assertEquals("Đã xử lý 40/120 chunk", analysis.status(queued.projectId(), queued.jobId()).message());
            progress.update(120, 120);
            assertEquals(99, analysis.status(queued.projectId(), queued.jobId()).progressPercent());
            try (var otherWorker = Executors.newSingleThreadExecutor()) {
                assertFalse(otherWorker.submit(worker::runNext).get(5, TimeUnit.SECONDS));
            }
            return new IndexingService.IndexStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of());
        });

        assertTrue(worker.runNext());
        mvc.perform(get(location).param("job_id", queued.jobId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("done"))
                .andExpect(jsonPath("$.progress_percent").value(100))
                .andExpect(jsonPath("$.result.commit_sha").value(COMMIT))
                .andExpect(jsonPath("$.job_id").value(queued.jobId()));
    }

    @Test
    void interruptedJobContinuesWithItsSavedUpstreamIdAndStoresFailure() throws Exception {
        AnalysisStatus queued = analysis.enqueue(repo(), "resume", "main");
        String upstreamId = "upstream-" + queued.jobId();
        when(upstream.startAnalyze(any())).thenReturn(new AnalyzeJobResponse(upstreamId, "processing", false));
        when(upstream.pollUntilDone(eq(upstreamId), any()))
                .thenThrow(new InterruptedException("Worker stopped"))
                .thenThrow(new Group21JobFailedException(upstreamId, "ANALYSIS_FAILED", "Không thể phân tích nhánh này."));

        try (var thread = Executors.newSingleThreadExecutor()) {
            assertTrue(thread.submit(worker::runNext).get(10, TimeUnit.SECONDS));
        }
        assertEquals("processing", analysis.status(queued.projectId(), queued.jobId()).status());

        var restartedWorker = new AnalysisJobWorker(runs, analysis, transactions, false);
        try {
            assertTrue(restartedWorker.runNext());
        } finally {
            restartedWorker.stop();
        }
        verify(upstream, times(1)).startAnalyze(any());
        AnalysisStatus failed = analysis.status(queued.projectId(), queued.jobId());
        assertEquals("failed", failed.status());
        assertEquals("GROUP21_JOB_FAILED", failed.errorCode());
        assertEquals("Không thể phân tích nhánh này.", failed.errorMessage());
    }

    @Test
    void resumeAtIndexingDoesNotRepeatUpstreamOrSourceSync() throws Exception {
        String repo = repo();
        AnalysisStatus queued = analysis.enqueue(repo, "resume-index", "main");
        String upstreamId = "upstream-" + queued.jobId();
        when(upstream.startAnalyze(any())).thenReturn(new AnalyzeJobResponse(upstreamId, "processing", false));
        when(upstream.pollUntilDone(eq(upstreamId), any())).thenReturn(
                new JobResult(upstreamId, "done", COMMIT, 100, false, null, List.of(), List.of()));
        var done = new IndexingService.IndexStats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, List.of());
        when(indexing.indexProject(eq(queued.projectId()), eq(COMMIT), any()))
                .thenAnswer(invocation -> {
                    Thread.currentThread().interrupt();
                    return done;
                })
                .thenReturn(done);

        try (var thread = Executors.newSingleThreadExecutor()) {
            assertTrue(thread.submit(worker::runNext).get(10, TimeUnit.SECONDS));
        }
        assertEquals("indexing", analysis.status(queued.projectId(), queued.jobId()).stage());
        assertTrue(worker.runNext());
        assertEquals("done", analysis.status(queued.projectId(), queued.jobId()).status());
        verify(upstream).startAnalyze(any());
        verify(upstream).pollUntilDone(eq(upstreamId), any());
        verify(sources).syncRepository(queued.projectId(), repo, COMMIT);
    }

    @Test
    void simultaneousSubmissionsCreateExactlyOneActiveJob() throws Exception {
        String url = repo();
        var barrier = new CyclicBarrier(2);
        Callable<Long> submit = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            try {
                return analysis.enqueue(url, "concurrent", "main").projectId();
            } catch (AlreadyAnalyzingException duplicate) {
                return -duplicate.projectId();
            }
        };

        try (var threads = Executors.newFixedThreadPool(2)) {
            var first = threads.submit(submit);
            var second = threads.submit(submit);
            long a = first.get(10, TimeUnit.SECONDS);
            long b = second.get(10, TimeUnit.SECONDS);
            assertEquals(-a, b);
            long projectId = Math.abs(a);
            AnalysisStatus queued = analysis.status(projectId, null);
            assertEquals("queued", queued.status());
            when(upstream.startAnalyze(any()))
                    .thenThrow(new Group21JobFailedException(queued.jobId(), "FAILED", null));
            assertTrue(worker.runNext());
            assertEquals("failed", analysis.status(projectId, queued.jobId()).status());
        }
    }

    private static String repo() {
        return "https://github.com/example/" + UUID.randomUUID();
    }
}
