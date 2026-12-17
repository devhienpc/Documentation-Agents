package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.dto.DriftClassificationResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DriftAlertServiceTest {

    private DriftAlertRepository repository;
    private DriftAlertService service;

    private static final long PROJECT_ID = 1L;

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String HEAD_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String DOC_ID =
            "doc_module_feature_auth";

    private static final String REASON =
            "Thay đổi thời hạn token";

    @BeforeEach
    void setUp() {

        repository = mock(DriftAlertRepository.class);

        service = new DriftAlertService(repository);

        when(repository.lockProjectAtBase(
                PROJECT_ID, BASE_SHA
        )).thenReturn(true);

        when(repository.documentExists(
                PROJECT_ID, DOC_ID
        )).thenReturn(true);
    }

    @Test
    void majorDrift_shouldSaveAlertAndMarkStale() {

        var result = new DriftClassificationResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        service.saveClassification(
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                List.of(DOC_ID),
                result
        );

        verify(repository).upsertAlert(
                eq(PROJECT_ID),
                anyString(),
                eq("MAJOR_DRIFT"),
                eq(DOC_ID),
                eq(BASE_SHA),
                eq(HEAD_SHA),
                eq(REASON)
        );

        verify(repository).markDocumentStale(
                PROJECT_ID,
                DOC_ID,
                REASON
        );
    }

    @Test
    void minorDrift_shouldSaveAlertWithoutStale() {

        var result = new DriftClassificationResult(
                "minor",
                List.of(DOC_ID),
                "Đổi tên biến"
        );

        service.saveClassification(
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                List.of(DOC_ID),
                result
        );

        verify(repository).upsertAlert(
                eq(PROJECT_ID),
                anyString(),
                eq("MINOR_DRIFT"),
                eq(DOC_ID),
                eq(BASE_SHA),
                eq(HEAD_SHA),
                eq("Đổi tên biến")
        );

        verify(repository, never()).markDocumentStale(
                anyLong(),
                anyString(),
                anyString()
        );
    }

    @Test
    void noChange_shouldNotSaveAlert() {

        var result = new DriftClassificationResult(
                "no_change",
                List.of(),
                "Không ảnh hưởng tài liệu"
        );

        service.saveClassification(
                PROJECT_ID,
                BASE_SHA,
                HEAD_SHA,
                List.of(DOC_ID),
                result
        );

        verifyNoInteractions(repository);
    }

    @Test
    void invalidStatus_shouldRejectResult() {

        var result = new DriftClassificationResult(
                "unknown",
                List.of(DOC_ID),
                REASON
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.saveClassification(
                        PROJECT_ID,
                        BASE_SHA,
                        HEAD_SHA,
                        List.of(DOC_ID),
                        result
                )
        );

        verifyNoInteractions(repository);
    }

    @Test
    void unknownDocument_shouldRejectResult() {

        var result = new DriftClassificationResult(
                "major_drift",
                List.of("fake_doc"),
                REASON
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> service.saveClassification(
                        PROJECT_ID,
                        BASE_SHA,
                        HEAD_SHA,
                        List.of(DOC_ID),
                        result
                )
        );

        verify(repository, never()).upsertAlert(
                anyLong(),
                anyString(),
                anyString(),
                anyString(),
                anyString(),
                anyString(),
                anyString()
        );
    }

    @Test
    void repeatedResult_shouldGenerateSameAlertCode() {

        var result = new DriftClassificationResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        for (int i = 0; i < 2; i++) {

            service.saveClassification(
                    PROJECT_ID,
                    BASE_SHA,
                    HEAD_SHA,
                    List.of(DOC_ID),
                    result
            );
        }

        var captor =
                org.mockito.ArgumentCaptor.forClass(
                        String.class
                );

        verify(repository, times(2)).upsertAlert(
                eq(PROJECT_ID),
                captor.capture(),
                eq("MAJOR_DRIFT"),
                eq(DOC_ID),
                eq(BASE_SHA),
                eq(HEAD_SHA),
                eq(REASON)
        );

        assertEquals(
                captor.getAllValues().get(0),
                captor.getAllValues().get(1)
        );

        assertEquals(
                64,
                captor.getValue().length()
        );
    }

    @Test
    void wrongBaseCommit_shouldRejectResult() {

        when(repository.lockProjectAtBase(
                PROJECT_ID, BASE_SHA
        )).thenReturn(false);

        var result = new DriftClassificationResult(
                "major_drift",
                List.of(DOC_ID),
                REASON
        );

        assertThrows(
                IllegalStateException.class,
                () -> service.saveClassification(
                        PROJECT_ID,
                        BASE_SHA,
                        HEAD_SHA,
                        List.of(DOC_ID),
                        result
                )
        );

        verify(repository, never()).upsertAlert(
                anyLong(),
                anyString(),
                anyString(),
                anyString(),
                anyString(),
                anyString(),
                anyString()
        );
    }
}