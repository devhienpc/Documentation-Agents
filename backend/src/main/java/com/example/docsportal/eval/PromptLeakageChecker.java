package com.example.docsportal.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Kiểm tra tự động chống rò rỉ dữ liệu ca đánh giá vào prompt hệ thống:
 * nếu văn bản prompt chứa bất kỳ chuỗi nào dài từ {@code minOverlapChars} (mặc định 40)
 * trùng với nội dung diff hoặc {@code description} của bất kỳ ca nào thì dừng và báo lỗi.
 */
public class PromptLeakageChecker {

    public static final int DEFAULT_MIN_OVERLAP_CHARS = 40;

    public record LeakageFinding(String caseId, String sourceField, String matchedSnippet) {
    }

    public record LeakageReport(boolean leaked, List<LeakageFinding> findings) {
    }

    public LeakageReport check(String promptText, List<DriftCase> cases, java.util.Map<String, String> patchesByCaseId) {
        return check(promptText, cases, patchesByCaseId, DEFAULT_MIN_OVERLAP_CHARS);
    }

    public LeakageReport check(
            String promptText,
            List<DriftCase> cases,
            java.util.Map<String, String> patchesByCaseId,
            int minOverlapChars) {
        if (promptText == null || promptText.isBlank() || cases == null || cases.isEmpty()) {
            return new LeakageReport(false, List.of());
        }
        String normPrompt = normalize(promptText);
        List<LeakageFinding> findings = new ArrayList<>();

        for (DriftCase dc : cases) {
            if (dc == null) {
                continue;
            }
            String descSnippet = findOverlap(normPrompt, normalize(dc.description()), minOverlapChars);
            if (descSnippet != null) {
                findings.add(new LeakageFinding(dc.caseId(), "description", descSnippet));
            }
            if (patchesByCaseId != null) {
                String patch = patchesByCaseId.get(dc.caseId());
                if (patch != null && !patch.isBlank()) {
                    String diffSnippet = findOverlap(normPrompt, normalize(patch), minOverlapChars);
                    if (diffSnippet != null) {
                        findings.add(new LeakageFinding(dc.caseId(), "diff", diffSnippet));
                    }
                }
            }
        }
        return new LeakageReport(!findings.isEmpty(), List.copyOf(findings));
    }

    private String findOverlap(String normPrompt, String normTarget, int minLen) {
        if (normTarget.length() < minLen || normPrompt.length() < minLen) {
            return null;
        }
        for (int i = 0; i <= normTarget.length() - minLen; i++) {
            String candidate = normTarget.substring(i, i + minLen);
            if (normPrompt.contains(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
    }
}
