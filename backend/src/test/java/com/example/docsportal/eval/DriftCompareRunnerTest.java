package com.example.docsportal.eval;

import com.example.docsportal.drift.DriftClassifier;
import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.DriftResult;
import com.example.docsportal.drift.DriftStatus;
import com.example.docsportal.drift.FileDiff;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DriftCompareRunnerTest {

    @TempDir
    Path tempDir;

    @Test
    void costGuardBlocksMissingConfirmAndExcessiveCalls() {
        assertThrows(IllegalStateException.class,
                () -> DriftCompareRunner.validateCostGuard(20, 200, false));
        assertThrows(IllegalStateException.class,
                () -> DriftCompareRunner.validateCostGuard(201, 200, true));
        DriftCompareRunner.validateCostGuard(20, 200, true);
    }

    @Test
    void holdoutLogWarnsOnSecondRunWithSamePromptVersion() throws Exception {
        Path logFile = tempDir.resolve("holdout_runs.log");

        String firstWarning = DriftCompareRunner.recordAndCheckHoldoutLog(
                logFile, "2026-12-23 10:00:00", "drift_v3", "gemini", 5);
        assertNull(firstWarning, "Lần chạy đầu tiên trên holdout không cảnh báo");

        String secondWarning = DriftCompareRunner.recordAndCheckHoldoutLog(
                logFile, "2026-12-23 10:05:00", "drift_v3", "gemini", 5);
        assertNotNull(secondWarning, "Lần chạy thứ hai cùng phiên bản prompt phải cảnh báo");
        assertTrue(secondWarning.contains("holdout đang bị dùng như tập chỉnh"));
    }

    @Test
    void compareSplitComputesFixedAndRegressedCasesAndConfusionMatrix() {
        DriftCase c1 = new DriftCase("c1", "b", "h", "r", List.of("a.js"), "d1", "major_drift", List.of("doc1"), "r", "rev", false, false);
        DriftCase c2 = new DriftCase("c2", "b", "h", "r", List.of("a.js"), "d2", "minor", List.of(), "r", "rev", false, false);

        DriftInput in1 = new DriftInput("1", "b", "h", List.of(new FileDiff("a.js", "-1\n+2", false)), List.of(), List.of());
        DriftInput in2 = new DriftInput("1", "b", "h", List.of(new FileDiff("a.js", "-x\n+y", false)), List.of(), List.of());

        List<DriftEvaluator.CaseInputPair> pairs = List.of(
                new DriftEvaluator.CaseInputPair(c1, in1),
                new DriftEvaluator.CaseInputPair(c2, in2)
        );

        // v2: c1 sai (minor), c2 đúng (minor)
        DriftClassifier v2 = in -> new DriftResult(true, DriftStatus.MINOR, List.of(), "v2", "drift_v2", "fake", 5, 100, 10, 5, false, null);
        // v3: c1 đúng (major_drift), c2 sai (major_drift)
        DriftClassifier v3 = in -> new DriftResult(true, DriftStatus.MAJOR_DRIFT, List.of("doc1"), "v3", "drift_v3", "fake", 5, 100, 10, 5, false, null);

        DriftCompareRunner.SplitComparison sc = DriftCompareRunner.compareSplit("tune", "2026-12-23", v2, v3, pairs, 1, 0.0);

        assertEquals(1, sc.fixedCases().size());
        assertEquals("c1", sc.fixedCases().get(0).caseId());
        assertEquals(1, sc.regressedCases().size());
        assertEquals("c2", sc.regressedCases().get(0).caseId());
        assertEquals(1, sc.v2Report().confusionMatrix().get(DriftStatus.MAJOR_DRIFT).get(DriftStatus.MINOR));
        assertEquals(1, sc.v3Report().confusionMatrix().get(DriftStatus.MINOR).get(DriftStatus.MAJOR_DRIFT));
    }
}
