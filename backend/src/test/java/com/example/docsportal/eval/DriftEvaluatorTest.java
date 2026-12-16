package com.example.docsportal.eval;

import com.example.docsportal.drift.DocContext;
import com.example.docsportal.drift.DriftClassifier;
import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.DriftResult;
import com.example.docsportal.drift.DriftStatus;
import com.example.docsportal.drift.FileDiff;
import com.example.docsportal.dto.SpecItem;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DriftEvaluatorTest {

    private DriftEvaluator.CaseInputPair makePair(
            String id, String label, List<String> expectedDocs, boolean ambiguous, boolean sample
    ) {
        DriftCase dc = new DriftCase(
                id, "base", "head", null, List.of("a.js"),
                "desc " + id, label, expectedDocs, "reason", "tester", ambiguous, sample
        );
        DriftInput input = new DriftInput(
                "1", "base", "head",
                List.of(new FileDiff("a.js", "- a\n+ b\n", false)),
                List.of(),
                List.of(new DocContext("doc-1", "Doc 1", "a.md", List.of(new SpecItem("k", "v")), List.of("n1")))
        );
        return new DriftEvaluator.CaseInputPair(dc, input);
    }

    @Test
    void computesMetricsConfusionMatrixAndFiltersAmbiguousAndSample() {
        List<DriftEvaluator.CaseInputPair> pairs = List.of(
                makePair("c1", "major_drift", List.of("doc-1"), false, false),
                makePair("c2", "major_drift", List.of("doc-1"), false, false),
                makePair("c3", "minor", List.of(), false, false),
                makePair("c4", "no_change", List.of(), false, false),
                makePair("c5-amb", "major_drift", List.of("doc-1"), true, false),
                makePair("c6-sample", "no_change", List.of(), false, true)
        );

        Map<String, DriftResult> fakeByCommit = Map.of(
                // c1: true major_drift, pred major_drift (TP)
                // c2: true major_drift, pred minor (MISSED)
                // c3: true minor, pred major_drift (FALSE ALARM)
                // c4: true no_change, pred no_change (TP)
        );
        DriftClassifier fakeClassifier = input -> {
            // Dùng caseId qua input? Ở đây mỗi case có cùng commit nên ta phân biệt bằng thứ tự hoặc dùng commit riêng
            return new DriftResult(true, DriftStatus.NO_CHANGE, List.of(), "ok", "drift_v2", "fake", 10, 100, null, null, false, null);
        };

        // Tạo input có toCommit riêng cho từng ca để fakeClassifier trả nhãn chính xác
        List<DriftEvaluator.CaseInputPair> keyedPairs = List.of(
                withCommit(pairs.get(0), "c1"),
                withCommit(pairs.get(1), "c2"),
                withCommit(pairs.get(2), "c3"),
                withCommit(pairs.get(3), "c4"),
                withCommit(pairs.get(4), "c5-amb"),
                withCommit(pairs.get(5), "c6-sample")
        );

        DriftClassifier keyedClassifier = input -> switch (input.toCommit()) {
            case "c1" -> new DriftResult(true, DriftStatus.MAJOR_DRIFT, List.of("doc-1"), "đúng", "drift_v2", "fake", 10, 100, null, null, false, null);
            case "c2" -> new DriftResult(true, DriftStatus.MINOR, List.of(), "bỏ sót", "drift_v2", "fake", 10, 100, null, null, false, null);
            case "c3" -> new DriftResult(true, DriftStatus.MAJOR_DRIFT, List.of("doc-1"), "báo nhầm", "drift_v2", "fake", 10, 100, null, null, false, null);
            case "c4" -> new DriftResult(true, DriftStatus.NO_CHANGE, List.of(), "đúng", "drift_v2", "fake", 10, 100, null, null, true, null);
            default -> throw new AssertionError("Không được gọi cho ca ambiguous hoặc sample trộn lẫn: " + input.toCommit());
        };

        DriftEvaluator evaluator = new DriftEvaluator();
        DriftEvaluator.DriftEvalReport report = evaluator.evaluate(
                "2026-12-16 22:00:00", keyedClassifier, keyedPairs, 1, 0.0, false, true
        );

        assertEquals(6, report.totalInputCases());
        assertEquals(1, report.skippedAmbiguousCount());
        // c5-amb bị bỏ qua, c6-sample không bị trộn vào ca thật => còn 4 ca
        assertEquals(4, report.evaluatedCasesCount());

        // Đúng 2/4 (c1, c4) = 50%
        assertEquals(2, report.overallAccuracy().numerator());
        assertEquals(4, report.overallAccuracy().denominator());

        // Báo nhầm: 1/2 (c3 trong {c3, c4})
        assertEquals(1, report.falseAlarmRate().numerator());
        assertEquals(2, report.falseAlarmRate().denominator());

        // Bỏ sót: 1/2 (c2 trong {c1, c2})
        assertEquals(1, report.missRate().numerator());
        assertEquals(2, report.missRate().denominator());

        // Ma trận nhầm lẫn
        assertEquals(1, report.confusionMatrix().get(DriftStatus.MAJOR_DRIFT).get(DriftStatus.MAJOR_DRIFT));
        assertEquals(1, report.confusionMatrix().get(DriftStatus.MAJOR_DRIFT).get(DriftStatus.MINOR));
        assertEquals(1, report.confusionMatrix().get(DriftStatus.MINOR).get(DriftStatus.MAJOR_DRIFT));
        assertEquals(1, report.confusionMatrix().get(DriftStatus.NO_CHANGE).get(DriftStatus.NO_CHANGE));

        // Precision & Recall nhãn major_drift: TP=1, Pred=2 (c1, c3), True=2 (c1, c2)
        var majorMetrics = report.perLabelMetrics().get(DriftStatus.MAJOR_DRIFT);
        assertEquals(1, majorMetrics.precision().numerator());
        assertEquals(2, majorMetrics.precision().denominator());
        assertEquals(1, majorMetrics.recall().numerator());
        assertEquals(2, majorMetrics.recall().denominator());
    }

    private DriftEvaluator.CaseInputPair withCommit(DriftEvaluator.CaseInputPair p, String toCommit) {
        DriftInput in = p.input();
        return new DriftEvaluator.CaseInputPair(
                p.driftCase(),
                new DriftInput(in.projectId(), in.fromCommit(), toCommit, in.diffs(), in.affectedNodes(), in.relatedDocs())
        );
    }
}
