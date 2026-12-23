package com.example.docsportal.eval;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DriftCaseSplitterTest {

    @Test
    void stratifiedSplitIsDeterministicPreservesExistingAndSkipsAmbiguousOrSample() {
        List<DriftCase> cases = List.of(
                makeCase("c1", "major_drift", false, false, null),
                makeCase("c2", "major_drift", false, false, null),
                makeCase("c3", "major_drift", false, false, "tune"),
                makeCase("c4", "minor", false, false, null),
                makeCase("c5", "minor", false, false, null),
                makeCase("c6", "no_change", false, false, null),
                makeCase("c7", "no_change", false, false, null),
                makeCase("c8", "major_drift", true, false, null),
                makeCase("c9", "minor", false, true, null)
        );

        DriftCaseSplitter splitter = new DriftCaseSplitter();
        DriftCaseSplitter.SplitResult run1 = splitter.proposeSplit(cases, 42L, 0.5);
        DriftCaseSplitter.SplitResult run2 = splitter.proposeSplit(cases, 42L, 0.5);

        assertEquals(run1.cases(), run2.cases(), "Cùng seed phải cho kết quả chia giống hệt nhau");
        assertEquals(2, run1.skippedAmbiguousOrSample());
        assertEquals(1, run1.preservedExistingSplit());

        // Giữ nguyên split đã có
        assertEquals("tune", run1.cases().get(2).split());
        // Không đụng ambiguous hoặc sample
        assertNull(run1.cases().get(7).split());
        assertNull(run1.cases().get(8).split());

        // Mỗi nhãn >= 2 ca chưa gán phải chia đều 1 tune, 1 holdout
        assertEquals(1, run1.holdoutCountsByLabel().get("major_drift"));
        assertEquals(2, run1.tuneCountsByLabel().get("major_drift")); // c3 preserved + 1 new
        assertEquals(1, run1.holdoutCountsByLabel().get("minor"));
        assertEquals(1, run1.tuneCountsByLabel().get("minor"));
        assertTrue(!run1.warnings().isEmpty(), "Phải cảnh báo khi mỗi nhóm có < 3 ca mỗi nhãn");
    }

    private DriftCase makeCase(String id, String label, boolean ambiguous, boolean sample, String split) {
        return new DriftCase(id, "base", "head", "repo", List.of("a.js"),
                "desc " + id, label, List.of(), "reason", "reviewer", ambiguous, sample, split);
    }
}
