package com.example.docsportal.eval;

import com.example.docsportal.drift.DriftClassifier;
import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.DriftResult;
import com.example.docsportal.drift.DriftStatus;
import com.example.docsportal.drift.FileDiff;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bộ đo độ chính xác, ma trận nhầm lẫn, tỷ lệ báo nhầm/bỏ sót và độ ổn định lặp cho {@link DriftClassifier}.
 */
public class DriftEvaluator {

    public record CaseInputPair(DriftCase driftCase, DriftInput input) {
    }

    public record RatioMetric(int numerator, int denominator, double rate) {
        public String formatted() {
            if (denominator == 0) {
                return "0/0 (N/A)";
            }
            return String.format(Locale.ROOT, "%d/%d (%.2f%%)", numerator, denominator, rate * 100.0);
        }
    }

    public record LabelMetrics(RatioMetric precision, RatioMetric recall) {
    }

    public record CaseOutcome(
            String caseId,
            String description,
            DriftStatus trueLabel,
            DriftStatus predictedLabel,
            boolean valid,
            boolean correct,
            boolean prefiltered,
            boolean inconsistentAcrossRepeats,
            List<String> expectedAffectedDocIds,
            List<String> candidateDocIds,
            List<String> predictedAffectedDocIds,
            String modelReason,
            String diffSnippet,
            String error
    ) {
        public boolean isFalseAlarm() {
            return valid
                    && (trueLabel == DriftStatus.MINOR || trueLabel == DriftStatus.NO_CHANGE)
                    && predictedLabel == DriftStatus.MAJOR_DRIFT;
        }

        public boolean isMissedMajor() {
            return trueLabel == DriftStatus.MAJOR_DRIFT
                    && (!valid || predictedLabel != DriftStatus.MAJOR_DRIFT);
        }
    }

    public record DriftEvalReport(
            String runTimestamp,
            String model,
            String promptVersion,
            double temperature,
            int repeats,
            boolean usingSampleCases,
            boolean usingTempInputBuilder,
            int totalInputCases,
            int skippedAmbiguousCount,
            int evaluatedCasesCount,
            Map<DriftStatus, Integer> labelDistribution,
            List<String> warnings,
            RatioMetric overallAccuracy,
            Map<DriftStatus, Map<DriftStatus, Integer>> confusionMatrix,
            int invalidCount,
            RatioMetric invalidRate,
            Map<DriftStatus, LabelMetrics> perLabelMetrics,
            RatioMetric falseAlarmRate,
            RatioMetric missRate,
            RatioMetric docSelectionPrecision,
            RatioMetric docSelectionRecall,
            RatioMetric candidateCoverageRecall,
            int inconsistentCasesCount,
            Double avgInputTokens,
            Double avgOutputTokens,
            double avgLatencyMs,
            int prefilteredRunsCount,
            int totalRunsCount,
            List<CaseOutcome> caseOutcomes,
            List<String> promptSuggestions
    ) {
    }

    public DriftEvalReport evaluate(
            String runTimestamp,
            DriftClassifier classifier,
            List<CaseInputPair> cases,
            int repeats,
            double temperature,
            boolean usingSampleCases,
            boolean usingTempInputBuilder
    ) {
        int effectiveRepeats = Math.max(1, repeats);
        int skippedAmbiguous = 0;
        List<CaseInputPair> filtered = new ArrayList<>();

        for (CaseInputPair pair : cases) {
            DriftCase dc = pair.driftCase();
            if (dc.ambiguous()) {
                skippedAmbiguous++;
                continue;
            }
            // Tuyệt đối không trộn ca mẫu với ca thật
            if (!usingSampleCases && dc.sample()) {
                continue;
            }
            filtered.add(pair);
        }

        Map<DriftStatus, Integer> labelDist = new EnumMap<>(DriftStatus.class);
        Map<DriftStatus, Map<DriftStatus, Integer>> confusion = new EnumMap<>(DriftStatus.class);
        for (DriftStatus s : DriftStatus.values()) {
            labelDist.put(s, 0);
            Map<DriftStatus, Integer> row = new EnumMap<>(DriftStatus.class);
            for (DriftStatus col : DriftStatus.values()) {
                row.put(col, 0);
            }
            confusion.put(s, row);
        }

        List<CaseOutcome> outcomes = new ArrayList<>();
        int correctCount = 0;
        int invalidRuns = 0;
        int totalRuns = 0;
        int prefilteredRuns = 0;
        int inconsistentCases = 0;

        int falseAlarmNum = 0;
        int falseAlarmDen = 0;
        int missNum = 0;
        int missDen = 0;

        int docPredCorrect = 0;
        int docPredTotal = 0;
        int docExpTotal = 0;
        int candidateCovered = 0;

        long latencySum = 0;
        long inTokSum = 0;
        int inTokCount = 0;
        long outTokSum = 0;
        int outTokCount = 0;

        String modelName = "unknown";
        String promptVersion = "unknown";

        for (CaseInputPair pair : filtered) {
            DriftCase dc = pair.driftCase();
            DriftStatus trueLabel = DriftStatus.fromJson(dc.label());
            if (trueLabel == null) {
                throw new IllegalArgumentException("Nhãn không hợp lệ trong case '" + dc.caseId() + "': " + dc.label());
            }
            labelDist.merge(trueLabel, 1, Integer::sum);

            List<DriftResult> runResults = new ArrayList<>(effectiveRepeats);
            for (int r = 0; r < effectiveRepeats; r++) {
                DriftResult res = classifier.classify(pair.input());
                runResults.add(res);
                totalRuns++;
                latencySum += res.latencyMs();
                if (res.prefiltered()) {
                    prefilteredRuns++;
                }
                if (!res.valid()) {
                    invalidRuns++;
                }
                if (res.inputTokens() != null) {
                    inTokSum += res.inputTokens();
                    inTokCount++;
                }
                if (res.outputTokens() != null) {
                    outTokSum += res.outputTokens();
                    outTokCount++;
                }
                if (res.model() != null && !res.model().isBlank()) {
                    modelName = res.model();
                }
                if (res.promptVersion() != null && !res.promptVersion().isBlank()) {
                    promptVersion = res.promptVersion();
                }
            }

            // Kiểm tra độ ổn định giữa các lần lặp
            boolean inconsistent = false;
            if (effectiveRepeats > 1) {
                DriftResult first = runResults.get(0);
                for (int r = 1; r < runResults.size(); r++) {
                    DriftResult other = runResults.get(r);
                    if (first.valid() != other.valid()
                            || first.status() != other.status()
                            || !Set.copyOf(first.affectedDocIds()).equals(Set.copyOf(other.affectedDocIds()))) {
                        inconsistent = true;
                        break;
                    }
                }
            }
            if (inconsistent) {
                inconsistentCases++;
            }

            DriftResult primary = runResults.get(0);
            boolean isCorrect = primary.valid() && primary.status() == trueLabel;
            if (isCorrect) {
                correctCount++;
            }
            if (primary.valid() && primary.status() != null) {
                confusion.get(trueLabel).merge(primary.status(), 1, Integer::sum);
            }

            if (trueLabel == DriftStatus.MINOR || trueLabel == DriftStatus.NO_CHANGE) {
                falseAlarmDen++;
                if (primary.valid() && primary.status() == DriftStatus.MAJOR_DRIFT) {
                    falseAlarmNum++;
                }
            } else if (trueLabel == DriftStatus.MAJOR_DRIFT) {
                missDen++;
                if (!primary.valid() || primary.status() != DriftStatus.MAJOR_DRIFT) {
                    missNum++;
                }
            }

            List<String> candidateIds = pair.input().relatedDocs().stream()
                    .map(d -> d.docId())
                    .toList();
            if (trueLabel == DriftStatus.MAJOR_DRIFT) {
                Set<String> expectedSet = new LinkedHashSet<>(dc.expectedAffectedDocIds());
                Set<String> candidateSet = new LinkedHashSet<>(candidateIds);
                Set<String> predictedSet = primary.valid() ? new LinkedHashSet<>(primary.affectedDocIds()) : Set.of();

                docExpTotal += expectedSet.size();
                docPredTotal += predictedSet.size();
                for (String predId : predictedSet) {
                    if (expectedSet.contains(predId)) {
                        docPredCorrect++;
                    }
                }
                for (String expId : expectedSet) {
                    if (candidateSet.contains(expId)) {
                        candidateCovered++;
                    }
                }
            }

            outcomes.add(new CaseOutcome(
                    dc.caseId(),
                    dc.description(),
                    trueLabel,
                    primary.status(),
                    primary.valid(),
                    isCorrect,
                    primary.prefiltered(),
                    inconsistent,
                    dc.expectedAffectedDocIds(),
                    candidateIds,
                    primary.affectedDocIds(),
                    primary.reason(),
                    extractShortDiffSnippet(pair.input().diffs()),
                    primary.error()
            ));
        }

        int evalCount = filtered.size();
        RatioMetric overallAcc = ratio(correctCount, evalCount);
        RatioMetric invalidRate = ratio(invalidRuns, totalRuns);
        RatioMetric falseAlarmRate = ratio(falseAlarmNum, falseAlarmDen);
        RatioMetric missRate = ratio(missNum, missDen);
        RatioMetric docPrec = ratio(docPredCorrect, docPredTotal);
        RatioMetric docRec = ratio(docPredCorrect, docExpTotal);
        RatioMetric candRec = ratio(candidateCovered, docExpTotal);

        Map<DriftStatus, LabelMetrics> perLabel = new EnumMap<>(DriftStatus.class);
        for (DriftStatus label : DriftStatus.values()) {
            int tp = confusion.get(label).get(label);
            int predSum = 0;
            for (DriftStatus row : DriftStatus.values()) {
                predSum += confusion.get(row).get(label);
            }
            int trueSum = labelDist.get(label);
            perLabel.put(label, new LabelMetrics(ratio(tp, predSum), ratio(tp, trueSum)));
        }

        List<String> warnings = new ArrayList<>();
        if (evalCount < 10) {
            warnings.add("Tổng số ca đánh giá là " + evalCount + " (< 10): số liệu chỉ mang tính gợi ý.");
        }
        for (Map.Entry<DriftStatus, Integer> entry : labelDist.entrySet()) {
            if (evalCount > 0 && entry.getValue() * 1.0 / evalCount > 0.70) {
                warnings.add(String.format(Locale.ROOT,
                        "Nhãn '%s' chiếm %.1f%% (> 70%%) số ca: số liệu chỉ mang tính gợi ý.",
                        entry.getKey().jsonValue(), entry.getValue() * 100.0 / evalCount));
            }
        }

        List<String> suggestions = buildSuggestions(outcomes, candRec);

        return new DriftEvalReport(
                runTimestamp,
                modelName,
                promptVersion,
                temperature,
                effectiveRepeats,
                usingSampleCases,
                usingTempInputBuilder,
                cases.size(),
                skippedAmbiguous,
                evalCount,
                labelDist,
                warnings,
                overallAcc,
                confusion,
                invalidRuns,
                invalidRate,
                perLabel,
                falseAlarmRate,
                missRate,
                docPrec,
                docRec,
                candRec,
                inconsistentCases,
                inTokCount > 0 ? (double) inTokSum / inTokCount : null,
                outTokCount > 0 ? (double) outTokSum / outTokCount : null,
                totalRuns > 0 ? (double) latencySum / totalRuns : 0.0,
                prefilteredRuns,
                totalRuns,
                outcomes,
                suggestions
        );
    }

    public String renderMarkdown(DriftEvalReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Báo cáo đánh giá bộ phân loại Doc-Drift\n\n");
        if (r.usingSampleCases()) {
            sb.append("> **CẢNH BÁO:** Đang chạy trên **ca MẪU** (`eval/drift_cases.sample.json`), **KHÔNG dùng làm số liệu báo cáo**.\n\n");
        }
        if (r.usingTempInputBuilder()) {
            sb.append("> **Lưu ý kỹ thuật:** Đang dùng `EvalDriftInputBuilder` bản tạm (coi mọi node thuộc file bị đổi là bị ảnh hưởng). TODO: thay bằng bộ đối chiếu diff thật của Phúc khi tích hợp.\n\n");
        }

        sb.append("## 1. Thông tin lần chạy\n\n");
        sb.append("- **Ngày chạy:** `").append(r.runTimestamp()).append("`\n");
        sb.append("- **Mô hình:** `").append(r.model()).append("`\n");
        sb.append("- **Phiên bản prompt (`drift.prompt-version`):** `").append(r.promptVersion()).append("`\n");
        sb.append("- **Nhiệt độ (`drift.temperature`):** `").append(r.temperature()).append("`\n");
        sb.append("- **Số lần lặp (`eval.repeats`):** `").append(r.repeats()).append("`\n");
        sb.append("- **Số ca đầu vào / Bỏ qua (`ambiguous=true`) / Đã đánh giá:** ")
                .append(r.totalInputCases()).append(" / ").append(r.skippedAmbiguousCount()).append(" / ").append(r.evaluatedCasesCount()).append("\n");
        sb.append("- **Phân bố nhãn thật:** ");
        sb.append("`no_change`=").append(r.labelDistribution().get(DriftStatus.NO_CHANGE))
                .append(", `minor`=").append(r.labelDistribution().get(DriftStatus.MINOR))
                .append(", `major_drift`=").append(r.labelDistribution().get(DriftStatus.MAJOR_DRIFT)).append("\n\n");

        if (!r.warnings().isEmpty()) {
            sb.append("### Cảnh báo cỡ mẫu / phân bố nhãn\n\n");
            for (String w : r.warnings()) {
                sb.append("- ").append(w).append("\n");
            }
            sb.append("\n");
        }

        sb.append("## 2. Bảng chỉ số tổng hợp\n\n");
        sb.append("| Chỉ số | Kết quả |\n");
        sb.append("| --- | --- |\n");
        sb.append("| Độ chính xác tổng (Accuracy) | ").append(r.overallAccuracy().formatted()).append(" |\n");
        sb.append("| Tỷ lệ báo nhầm (False Alarm Rate) | ").append(r.falseAlarmRate().formatted()).append(" |\n");
        sb.append("| Tỷ lệ bỏ sót (Miss Rate) | ").append(r.missRate().formatted()).append(" |\n");
        sb.append("| Chọn tài liệu (`major_drift`) — Precision | ").append(r.docSelectionPrecision().formatted()).append(" |\n");
        sb.append("| Chọn tài liệu (`major_drift`) — Recall | ").append(r.docSelectionRecall().formatted()).append(" |\n");
        sb.append("| Độ phủ tài liệu ứng viên (`relatedDocs` vs expected) | ").append(r.candidateCoverageRecall().formatted()).append(" |\n");
        sb.append("| Tỷ lệ đầu ra không hợp lệ (`valid=false`) | ").append(r.invalidRate().formatted()).append(" |\n");
        sb.append("| Độ ổn định lặp (số ca không nhất quán) | ").append(r.inconsistentCasesCount()).append("/").append(r.evaluatedCasesCount()).append(" |\n");
        sb.append("| Số lượt tiền lọc (không gọi LLM) | ").append(r.prefilteredRunsCount()).append("/").append(r.totalRunsCount()).append(" |\n");
        sb.append("| Độ trễ trung bình | ").append(String.format(Locale.ROOT, "%.1f ms", r.avgLatencyMs())).append(" |\n");
        sb.append("| Token đầu vào trung bình | ").append(r.avgInputTokens() != null ? String.format(Locale.ROOT, "%.1f", r.avgInputTokens()) : "N/A").append(" |\n");
        sb.append("| Token đầu ra trung bình | ").append(r.avgOutputTokens() != null ? String.format(Locale.ROOT, "%.1f", r.avgOutputTokens()) : "N/A").append(" |\n\n");

        sb.append("### Precision & Recall theo từng nhãn\n\n");
        sb.append("| Nhãn | Precision | Recall |\n");
        sb.append("| --- | --- | --- |\n");
        for (DriftStatus s : DriftStatus.values()) {
            LabelMetrics lm = r.perLabelMetrics().get(s);
            sb.append("| `").append(s.jsonValue()).append("` | ")
                    .append(lm.precision().formatted()).append(" | ")
                    .append(lm.recall().formatted()).append(" |\n");
        }
        sb.append("\n");

        sb.append("## 3. Ma trận nhầm lẫn 3x3 (Hàng: nhãn thật, Cột: dự đoán)\n\n");
        sb.append("| Thật \\ Dự đoán | `no_change` | `minor` | `major_drift` |\n");
        sb.append("| --- | ---: | ---: | ---: |\n");
        for (DriftStatus row : DriftStatus.values()) {
            Map<DriftStatus, Integer> cols = r.confusionMatrix().get(row);
            sb.append("| `").append(row.jsonValue()).append("` | ")
                    .append(cols.get(DriftStatus.NO_CHANGE)).append(" | ")
                    .append(cols.get(DriftStatus.MINOR)).append(" | ")
                    .append(cols.get(DriftStatus.MAJOR_DRIFT)).append(" |\n");
        }
        sb.append("\n");

        sb.append("## 4. Bảng chi tiết từng ca\n\n");
        sb.append("| Mã ca | Mô tả | Nhãn thật | Dự đoán | Đúng/Sai | Tiền lọc | Lý do mô hình |\n");
        sb.append("| --- | --- | --- | --- | --- | --- | --- |\n");
        for (CaseOutcome o : r.caseOutcomes()) {
            String predStr = o.valid() && o.predictedLabel() != null ? o.predictedLabel().jsonValue() : "INVALID";
            String reasonStr = o.modelReason() != null ? o.modelReason().replace("|", "\\|").replace("\n", " ") : (o.error() != null ? o.error() : "");
            sb.append("| `").append(o.caseId()).append("` | ")
                    .append(o.description() != null ? o.description().replace("|", "\\|") : "").append(" | `")
                    .append(o.trueLabel().jsonValue()).append("` | `")
                    .append(predStr).append("` | ")
                    .append(o.correct() ? "Đúng" : "Sai").append(" | ")
                    .append(o.prefiltered() ? "Có" : "Không").append(" | ")
                    .append(reasonStr).append(" |\n");
        }
        sb.append("\n");

        sb.append("## 5. Danh sách ca BÁO NHẦM và ca BỎ SÓT\n\n");
        List<CaseOutcome> errors = r.caseOutcomes().stream()
                .filter(o -> o.isFalseAlarm() || o.isMissedMajor())
                .toList();
        if (errors.isEmpty()) {
            sb.append("_Không có ca báo nhầm hay bỏ sót nào trong lần chạy này._\n\n");
        } else {
            sb.append("| Loại lỗi | Mã ca | Đoạn diff ngắn | Lý do mô hình | Nguyên nhân thật (người điền) |\n");
            sb.append("| --- | --- | --- | --- | --- |\n");
            for (CaseOutcome e : errors) {
                String type = e.isFalseAlarm() ? "BÁO NHẦM" : "BỎ SÓT";
                String snippet = e.diffSnippet() != null ? e.diffSnippet().replace("|", "\\|").replace("\n", " ") : "";
                String reason = e.modelReason() != null ? e.modelReason().replace("|", "\\|").replace("\n", " ") : (e.error() != null ? e.error() : "");
                sb.append("| ").append(type).append(" | `").append(e.caseId()).append("` | `")
                        .append(snippet).append("` | ")
                        .append(reason).append(" |  |\n");
            }
            sb.append("\n");
        }

        sb.append("## 6. Đề xuất chỉnh prompt\n\n");
        for (String sug : r.promptSuggestions()) {
            sb.append("- ").append(sug).append("\n");
        }
        return sb.toString();
    }

    private List<String> buildSuggestions(List<CaseOutcome> outcomes, RatioMetric candidateCoverage) {
        List<String> suggestions = new ArrayList<>();
        long falseAlarms = outcomes.stream().filter(CaseOutcome::isFalseAlarm).count();
        long missed = outcomes.stream().filter(CaseOutcome::isMissedMajor).count();
        if (falseAlarms > 0) {
            suggestions.add("Có " + falseAlarms + " ca BÁO NHẦM: bổ sung thêm ví dụ ranh giới giữa đổi cấu trúc nội bộ (`minor`) và thay đổi hành vi được tài liệu mô tả (`major_drift`).");
        }
        if (missed > 0) {
            suggestions.add("Có " + missed + " ca BỎ SÓT: nhấn mạnh hơn các thay đổi tham số/hằng số/trạng thái trả về được nhắc trong specs của tài liệu.");
        }
        if (candidateCoverage.denominator() > 0 && candidateCoverage.rate() < 1.0) {
            suggestions.add("Độ phủ tài liệu ứng viên (`relatedDocs`) đạt " + candidateCoverage.formatted()
                    + " (< 100%): cần kiểm tra lại bước đối chiếu diff (`EvalDriftInputBuilder` / `DiffMapper`) trước khi chỉnh prompt.");
        }
        if (suggestions.isEmpty()) {
            suggestions.add("Chưa ghi nhận lỗi báo nhầm hoặc bỏ sót trên tập ca hiện tại; cần bổ sung tập ca thật đa dạng hơn để đánh giá thêm.");
        }
        return suggestions;
    }

    private static String extractShortDiffSnippet(List<FileDiff> diffs) {
        if (diffs == null || diffs.isEmpty()) {
            return "";
        }
        String patch = diffs.get(0).patch();
        if (patch == null) {
            return "";
        }
        String compact = patch.replaceAll("\\s+", " ").trim();
        return compact.length() > 140 ? compact.substring(0, 140) + "..." : compact;
    }

    private static RatioMetric ratio(int num, int den) {
        return new RatioMetric(num, den, den == 0 ? 0.0 : (double) num / den);
    }
}
