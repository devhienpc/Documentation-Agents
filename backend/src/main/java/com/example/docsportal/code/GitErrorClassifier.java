package com.example.docsportal.code;

import java.util.Locale;

/**
 * Phân loại lỗi từ stdout/stderr của lệnh git khi thao tác với GitHub
 * thành mã lỗi chuẩn và thông báo tiếng Việt rõ ràng.
 */
public final class GitErrorClassifier {

    private GitErrorClassifier() {
    }

    public static DriftDiffException classify(
            String rawOutput,
            String repoUrl,
            String commitSha,
            Throwable cause
    ) {
        String text = rawOutput == null ? "" : rawOutput.trim();
        String lower = text.toLowerCase(Locale.ROOT);
        String shortSha = formatShortSha(commitSha);
        String targetRepo = (repoUrl == null || repoUrl.isBlank()) ? "repository" : repoUrl;

        // 1. Bị giới hạn tần suất (rate limit) từ GitHub
        if (lower.contains("rate limit")
                || lower.contains("too many requests")
                || lower.contains("http 429")
                || lower.contains("returned error: 429")
                || lower.contains("secondary rate limit")) {
            return DriftDiffException.rateLimited(
                    "GitHub đang giới hạn tần suất truy cập (rate limit) khi truy vấn " + targetRepo
                            + ". Vui lòng đợi một lúc rồi thử lại.",
                    cause
            );
        }

        // 2. Repo/fork không công khai, bị từ chối quyền truy cập hoặc GitHub không khả dụng
        if (lower.contains("could not read username")
                || lower.contains("terminal prompts disabled")
                || lower.contains("authentication failed")
                || lower.contains("permission denied")
                || lower.contains("access denied")
                || lower.contains("returned error: 403")
                || lower.contains("http 403")
                || lower.contains("returned error: 401")
                || lower.contains("http 401")) {
            return DriftDiffException.githubUnavailable(
                    "Repository hoặc fork không công khai, hoặc không có quyền truy cập GitHub (" + targetRepo + ").",
                    cause
            );
        }

        // 3. Không tìm thấy commit cụ thể
        if (lower.contains("bad object")
                || lower.contains("unknown revision")
                || lower.contains("not a valid object name")
                || lower.contains("reference is not a tree")
                || lower.contains("fatal: pathspec")
                || lower.contains("did not match any")
                || lower.contains("no such commit")
                || lower.contains("cannot find commit")
                || (commitSha != null && !commitSha.isBlank()
                && lower.contains(commitSha.toLowerCase(Locale.ROOT))
                && lower.contains("not found"))) {
            String commitLabel = shortSha.isEmpty() ? "yêu cầu" : shortSha;
            return DriftDiffException.notFound(
                    "Không tìm thấy commit " + commitLabel + " trên repository " + targetRepo
                            + " (commit có thể đã bị xóa, force-push hoặc chưa đẩy lên GitHub).",
                    cause
            );
        }

        // 4. Không tìm thấy repository / fork
        if (lower.contains("repository not found")
                || (lower.contains("repository") && lower.contains("not found"))
                || lower.contains("returned error: 404")
                || lower.contains("http 404")
                || lower.contains("couldn't find remote ref")
                || lower.contains("does not appear to be a git repository")) {
            return DriftDiffException.notFound(
                    "Không tìm thấy repository hoặc fork trên GitHub (" + targetRepo
                            + "). Kiểm tra lại đường dẫn hoặc quyền công khai.",
                    cause
            );
        }

        // 5. Lỗi mạng / timeout / GitHub tạm ngừng
        if (lower.contains("could not resolve host")
                || lower.contains("failed to connect")
                || lower.contains("unable to access")
                || lower.contains("connection refused")
                || lower.contains("connection reset")
                || lower.contains("timed out")
                || lower.contains("quá thời gian")
                || lower.contains("returned error: 500")
                || lower.contains("returned error: 502")
                || lower.contains("returned error: 503")
                || lower.contains("returned error: 504")) {
            return DriftDiffException.githubUnavailable(
                    "Không thể kết nối tới GitHub để lấy dữ liệu cho " + targetRepo
                            + " (GitHub tạm thời không khả dụng hoặc hết thời gian chờ).",
                    cause
            );
        }

        // 6. Fallback mặc định
        String detail = text.length() > 240 ? text.substring(0, 240) + "..." : text;
        return DriftDiffException.githubUnavailable(
                "Không thể lấy dữ liệu Git từ GitHub cho " + targetRepo
                        + (shortSha.isEmpty() ? "" : " (commit " + shortSha + ")")
                        + (detail.isEmpty() ? "." : ": " + detail),
                cause
        );
    }

    public static DriftDiffException classifyTimeout(String repoUrl, String commitSha, Throwable cause) {
        String shortSha = formatShortSha(commitSha);
        String targetRepo = (repoUrl == null || repoUrl.isBlank()) ? "repository" : repoUrl;
        return DriftDiffException.githubUnavailable(
                "Quá thời gian kết nối GitHub khi lấy dữ liệu cho " + targetRepo
                        + (shortSha.isEmpty() ? "" : " (commit " + shortSha + ")") + ".",
                cause
        );
    }

    private static String formatShortSha(String commitSha) {
        if (commitSha == null || commitSha.isBlank()) {
            return "";
        }
        String trimmed = commitSha.trim();
        return trimmed.length() > 7 ? trimmed.substring(0, 7) : trimmed;
    }
}
