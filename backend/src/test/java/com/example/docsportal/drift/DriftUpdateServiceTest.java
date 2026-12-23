package com.example.docsportal.drift;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DriftUpdateServiceTest {

    private static final String HEAD_SHA = "c37b80797cee775d7b9e490816d10a6cc34663b2";
    private static final String JOB_ID = "job-42";

    private Group21Client group21Client;
    private DriftUpdateService service;

    @BeforeEach
    void setUp() {
        group21Client = mock(Group21Client.class);
        service = new DriftUpdateService(group21Client);
    }

    @Test
    void requestUpdatedDocumentsSendsRequestAndChecksExpectedDocument() throws Exception {
        var document = new DocumentDto(
                "doc-auth",
                "Authentication",
                "docs/auth.md",
                "Updated auth docs",
                null,
                List.of("auth.login"),
                List.of()
        );
        JobResult result = jobResult(JOB_ID, "done", HEAD_SHA, List.of(document));
        when(group21Client.startAnalyze(any(AnalyzeRequest.class)))
                .thenReturn(new AnalyzeJobResponse(JOB_ID, "processing", false));
        when(group21Client.pollUntilDone(JOB_ID)).thenReturn(result);

        JobResult actual = service.requestUpdatedDocuments(
                "owner",
                "repo",
                "feature/auth",
                HEAD_SHA,
                List.of("src/Auth.java"),
                "doc-auth"
        );

        assertSame(result, actual);
        ArgumentCaptor<AnalyzeRequest> requestCaptor = ArgumentCaptor.forClass(AnalyzeRequest.class);
        verify(group21Client).startAnalyze(requestCaptor.capture());
        assertEquals("https://github.com/owner/repo", requestCaptor.getValue().repoUrl());
        assertEquals("feature/auth", requestCaptor.getValue().branch());
        assertEquals(HEAD_SHA, requestCaptor.getValue().commitSha());
        assertEquals(List.of("src/Auth.java"), requestCaptor.getValue().changedFiles());
        verify(group21Client).pollUntilDone(JOB_ID);
    }

    @Test
    void requestUpdatedDocumentsAllowsEmptyChangedFiles() throws Exception {
        JobResult result = jobResult(JOB_ID, "completed", HEAD_SHA, List.of());
        when(group21Client.startAnalyze(any(AnalyzeRequest.class)))
                .thenReturn(new AnalyzeJobResponse(JOB_ID, "processing", false));
        when(group21Client.pollUntilDone(JOB_ID)).thenReturn(result);

        assertSame(result, service.requestUpdatedDocuments(
                "owner", "repo", "main", HEAD_SHA, List.of(), null
        ));

        ArgumentCaptor<AnalyzeRequest> requestCaptor = ArgumentCaptor.forClass(AnalyzeRequest.class);
        verify(group21Client).startAnalyze(requestCaptor.capture());
        assertEquals(List.of(), requestCaptor.getValue().changedFiles());
    }

    @Test
    void requestUpdatedDocumentsRejectsInvalidRepositoryShaAndBlankChangedFile() {
        assertThrows(IllegalArgumentException.class, () ->
                service.requestUpdatedDocuments("bad/owner", "repo", "main", HEAD_SHA, List.of(), null));
        assertThrows(IllegalArgumentException.class, () ->
                service.requestUpdatedDocuments("owner", "repo", "main", "not-a-sha", List.of(), null));
        assertThrows(IllegalArgumentException.class, () ->
                service.requestUpdatedDocuments("owner", "repo", "main", HEAD_SHA, List.of(" "), null));

        verifyNoInteractions(group21Client);
    }

    @Test
    void requestUpdatedDocumentsRejectsMismatchedCommitJobAndDocument() throws Exception {
        when(group21Client.startAnalyze(any(AnalyzeRequest.class)))
                .thenReturn(new AnalyzeJobResponse(JOB_ID, "processing", false));

        when(group21Client.pollUntilDone(JOB_ID))
                .thenReturn(jobResult(JOB_ID, "done", "58629bb3d8713716511c1c59263c3f8c86816474", List.of()));
        assertThrows(IllegalStateException.class, () ->
                service.requestUpdatedDocuments("owner", "repo", "main", HEAD_SHA, List.of(), null));

        when(group21Client.pollUntilDone(JOB_ID))
                .thenReturn(jobResult("different-job", "done", HEAD_SHA, List.of()));
        assertThrows(IllegalStateException.class, () ->
                service.requestUpdatedDocuments("owner", "repo", "main", HEAD_SHA, List.of(), null));

        when(group21Client.pollUntilDone(JOB_ID))
                .thenReturn(jobResult(JOB_ID, "done", HEAD_SHA, List.of()));
        assertThrows(IllegalStateException.class, () ->
                service.requestUpdatedDocuments("owner", "repo", "main", HEAD_SHA, List.of(), "missing-doc"));
    }

    private JobResult jobResult(String jobId, String status, String commitSha, List<DocumentDto> documents) {
        return new JobResult(jobId, status, commitSha, null, false, null, List.of(), documents);
    }
}
