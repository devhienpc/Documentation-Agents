package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftUpdateRepository;
import com.example.docsportal.domain.DriftUpdateRepository.UpdateJob;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DriftUpdateRecoveryInitializerTest {

    @Test
    void recoverStuckUpdates_shouldRevertProcessingJobsAndOrphans() {
        DriftUpdateRepository repo = mock(DriftUpdateRepository.class);
        UpdateJob stuckJob = new UpdateJob(6L, "job-stuck-1", "921da6805c74df8fac057987e626eb25fb660406");
        when(repo.findProcessingJobs()).thenReturn(List.of(stuckJob));
        when(repo.resetOrphanUpdatingAlerts()).thenReturn(1);
        when(repo.resetStuckProcessingProjects()).thenReturn(1);

        DriftUpdateRecoveryInitializer initializer = new DriftUpdateRecoveryInitializer(repo, true);
        int recovered = initializer.recoverStuckUpdates();

        assertEquals(2, recovered);
        verify(repo).markJobFailed(
                eq(stuckJob),
                eq(DriftUpdateRecoveryInitializer.CODE_INTERRUPTED_BY_RESTART),
                contains("khởi động lại")
        );
        verify(repo).restoreProjectReadyIfNoActiveJobs(6L);
        verify(repo).resetOrphanUpdatingAlerts();
        verify(repo).resetStuckProcessingProjects();
    }

    @Test
    void disabledRecovery_shouldNotQueryRepository() {
        DriftUpdateRepository repo = mock(DriftUpdateRepository.class);
        DriftUpdateRecoveryInitializer initializer = new DriftUpdateRecoveryInitializer(repo, false);

        initializer.run(null);

        verifyNoInteractions(repo);
    }
}
