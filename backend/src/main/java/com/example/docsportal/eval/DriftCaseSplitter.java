package com.example.docsportal.eval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Công cụ chia phân tầng bộ ca Doc-Drift thành hai nhóm {@code tune} và {@code holdout}.
 * Mặc định CHỈ ghi đề xuất ra {@code eval/drift_split.proposed.json} và KHÔNG sửa {@code eval/drift_cases.json}
 * trừ khi có cờ {@code --apply} tường minh.
 */
public class DriftCaseSplitter {

    public static final String SPLIT_TUNE = "tune";
    public static final String SPLIT_HOLDOUT = "holdout";

    public record SplitResult(
            List<DriftCase> cases,
            Map<String, Integer> tuneCountsByLabel,
            Map<String, Integer> holdoutCountsByLabel,
            int skippedAmbiguousOrSample,
            int preservedExistingSplit,
            List<String> warnings
    ) {
    }

    public SplitResult proposeSplit(List<DriftCase> inputCases, long seed, double holdoutRatio) {
        if (holdoutRatio <= 0.0 || holdoutRatio >= 1.0) {
            throw new IllegalArgumentException("holdoutRatio phải nằm trong (0, 1)");
        }

        Map<String, List<Integer>> unassignedByLabel = new LinkedHashMap<>();
        List<DriftCase> result = new ArrayList<>(inputCases);
        int skipped = 0;
        int preserved = 0;

        for (int i = 0; i < inputCases.size(); i++) {
            DriftCase dc = inputCases.get(i);
            if (dc.ambiguous() || dc.sample()) {
                skipped++;
                continue;
            }
            if (dc.split() != null && !dc.split().isBlank()) {
                preserved++;
                continue;
            }
            String label = dc.label() != null ? dc.label().trim().toLowerCase(Locale.ROOT) : "unknown";
            unassignedByLabel.computeIfAbsent(label, k -> new ArrayList<>()).add(i);
        }

        Random rng = new Random(seed);
        for (Map.Entry<String, List<Integer>> entry : unassignedByLabel.entrySet()) {
            List<Integer> indices = new ArrayList<>(entry.getValue());
            Collections.shuffle(indices, rng);
            int holdoutCount = (int) Math.round(indices.size() * holdoutRatio);
            // Nếu có >= 2 ca cùng nhãn, cố gắng không dồn hết về 1 nhóm
            if (indices.size() >= 2) {
                holdoutCount = Math.max(1, Math.min(indices.size() - 1, holdoutCount));
            }
            for (int k = 0; k < indices.size(); k++) {
                int idx = indices.get(k);
                String assigned = (k < holdoutCount) ? SPLIT_HOLDOUT : SPLIT_TUNE;
                DriftCase old = result.get(idx);
                result.set(idx, withSplit(old, assigned));
            }
        }

        Map<String, Integer> tuneCounts = new LinkedHashMap<>();
        Map<String, Integer> holdoutCounts = new LinkedHashMap<>();
        int tuneTotal = 0;
        int holdoutTotal = 0;

        for (DriftCase dc : result) {
            if (dc.ambiguous() || dc.sample() || dc.split() == null) {
                continue;
            }
            String label = dc.label() != null ? dc.label().trim().toLowerCase(Locale.ROOT) : "unknown";
            if (SPLIT_TUNE.equalsIgnoreCase(dc.split())) {
                tuneCounts.merge(label, 1, Integer::sum);
                tuneTotal++;
            } else if (SPLIT_HOLDOUT.equalsIgnoreCase(dc.split())) {
                holdoutCounts.merge(label, 1, Integer::sum);
                holdoutTotal++;
            }
        }

        List<String> warnings = new ArrayList<>();
        checkGroupWarnings(SPLIT_TUNE, tuneCounts, tuneTotal, warnings);
        checkGroupWarnings(SPLIT_HOLDOUT, holdoutCounts, holdoutTotal, warnings);

        return new SplitResult(
                List.copyOf(result),
                tuneCounts,
                holdoutCounts,
                skipped,
                preserved,
                List.copyOf(warnings)
        );
    }

    private void checkGroupWarnings(
            String splitName,
            Map<String, Integer> countsByLabel,
            int total,
            List<String> warnings) {
        if (total == 0) {
            warnings.add("Nhóm '" + splitName + "' không có ca nào.");
            return;
        }
        for (String expectedLabel : List.of("no_change", "minor", "major_drift")) {
            int count = countsByLabel.getOrDefault(expectedLabel, 0);
            if (count < 3) {
                warnings.add("Nhóm '" + splitName + "' có dưới 3 ca nhãn '" + expectedLabel + "' (" + count + " ca).");
            }
        }
        for (Map.Entry<String, Integer> e : countsByLabel.entrySet()) {
            double share = e.getValue() * 100.0 / total;
            if (share > 70.0) {
                warnings.add(String.format(Locale.ROOT,
                        "Nhóm '%s' có nhãn '%s' chiếm %.1f%% (> 70%%).",
                        splitName, e.getKey(), share));
            }
        }
    }

    private DriftCase withSplit(DriftCase dc, String split) {
        return new DriftCase(
                dc.caseId(),
                dc.baseSha(),
                dc.caseSha(),
                dc.forkRepo(),
                dc.changedFiles(),
                dc.description(),
                dc.label(),
                dc.expectedAffectedDocIds(),
                dc.reason(),
                dc.labeledBy(),
                dc.ambiguous(),
                dc.sample(),
                split
        );
    }

    public static void main(String[] args) throws IOException {
        boolean apply = false;
        long seed = Long.parseLong(System.getProperty("eval.split.seed", "42"));
        double holdoutRatio = Double.parseDouble(System.getProperty("eval.split.holdout-ratio", "0.5"));
        for (String arg : args) {
            if ("--apply".equals(arg)) {
                apply = true;
            }
        }

        ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
        Path casesPath = resolvePath("eval/drift_cases.json");
        Path proposedPath = resolvePath("eval/drift_split.proposed.json");

        List<DriftCase> input = mapper.readValue(casesPath.toFile(), new TypeReference<List<DriftCase>>() {});
        DriftCaseSplitter splitter = new DriftCaseSplitter();
        SplitResult res = splitter.proposeSplit(input, seed, holdoutRatio);

        Files.createDirectories(proposedPath.getParent());
        Files.writeString(proposedPath, mapper.writeValueAsString(res.cases()), StandardCharsets.UTF_8);

        System.out.println("=== DRIFT CASE SPLIT PROPOSAL ===");
        System.out.println("Seed: " + seed + ", holdoutRatio: " + holdoutRatio);
        System.out.println("Proposed file: " + proposedPath.toAbsolutePath());
        System.out.println("Tune counts: " + res.tuneCountsByLabel());
        System.out.println("Holdout counts: " + res.holdoutCountsByLabel());
        System.out.println("Skipped (ambiguous/sample): " + res.skippedAmbiguousOrSample());
        System.out.println("Preserved existing split: " + res.preservedExistingSplit());
        if (!res.warnings().isEmpty()) {
            System.out.println("WARNINGS:");
            for (String w : res.warnings()) {
                System.out.println("  - " + w);
            }
        }
        if (apply) {
            Files.writeString(casesPath, mapper.writeValueAsString(res.cases()), StandardCharsets.UTF_8);
            System.out.println("APPLIED split to: " + casesPath.toAbsolutePath());
        } else {
            System.out.println("(Dry-run mode: drift_cases.json was NOT modified. Pass --apply to write.)");
        }
    }

    private static Path resolvePath(String rawPath) {
        Path direct = Path.of(rawPath);
        if (Files.exists(direct) || (direct.getParent() != null && Files.exists(direct.getParent()))) {
            return direct;
        }
        Path parent = Path.of("..").resolve(rawPath).normalize();
        if (Files.exists(parent) || (parent.getParent() != null && Files.exists(parent.getParent()))) {
            return parent;
        }
        return direct;
    }
}
