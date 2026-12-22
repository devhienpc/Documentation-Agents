package com.example.docsportal.code;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class GitDiffParser {

    // Khớp header hunk: @@ -12,5 +14,7 @@ hoặc @@ -12 +14 @@
    private static final Pattern HUNK_HEADER_PATTERN =
            Pattern.compile("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@");

    private GitDiffParser() {
    }

    public record LineRange(int startLine, int endLine, boolean pureInsertion) {
        public boolean overlaps(int nodeStartLine, int nodeEndLine) {
            if (pureInsertion) {
                // Chèn dòng mới vào giữa [nodeStartLine, nodeEndLine] làm lệch nội dung node
                return nodeStartLine <= startLine && startLine < nodeEndLine;
            }
            return nodeStartLine <= endLine && nodeEndLine >= startLine;
        }
    }

    public record FileDiff(
            String oldPath,
            String newPath,
            boolean deleted,
            List<LineRange> oldLineRanges
    ) {
        public boolean added() {
            return oldPath == null && newPath != null;
        }

        public boolean renamed() {
            return oldPath != null
                    && newPath != null
                    && !oldPath.equals(newPath);
        }
    }

    public static Map<String, FileDiff> parseUnifiedDiff(String diffOutput) {
        Map<String, FileDiff> result = new LinkedHashMap<>();

        if (diffOutput == null || diffOutput.isBlank()) {
            return result;
        }

        String currentOldPath = null;
        String currentNewPath = null;
        boolean currentDeleted = false;
        List<LineRange> currentRanges = new ArrayList<>();

        // NEW: Theo dõi vị trí thực tế trong hunk
        int oldLine = 0;
        int oldRemaining = 0;
        int newRemaining = 0;

        String[] lines = diffOutput.split("\\r?\\n");

        for (String line : lines) {

            // NEW: Xử lý nội dung hunk trước metadata
            if (oldRemaining > 0 || newRemaining > 0) {

                if (line.startsWith("\\ No newline")) {
                    continue;
                }

                if (line.startsWith(" ")) {
                    // Context: không phải dòng thay đổi
                    oldLine++;
                    oldRemaining--;
                    newRemaining--;
                    continue;
                }

                if (line.startsWith("-")) {
                    // Dòng bị xóa hoặc thay thế
                    currentRanges.add(
                            new LineRange(oldLine, oldLine, false)
                    );

                    oldLine++;
                    oldRemaining--;
                    continue;
                }

                if (line.startsWith("+")) {
                    // Chèn dòng mới tại vị trí sau dòng cũ
                    int anchor = Math.max(0, oldLine - 1);

                    // Không tạo insertion riêng nếu đây là replacement
                    if (currentRanges.isEmpty()
                            || currentRanges.get(
                            currentRanges.size() - 1
                    ).endLine() != anchor
                            || currentRanges.get(
                            currentRanges.size() - 1
                    ).pureInsertion()) {

                        LineRange insertion =
                                new LineRange(anchor, anchor, true);

                        if (!currentRanges.contains(insertion)) {
                            currentRanges.add(insertion);
                        }
                    }

                    newRemaining--;
                    continue;
                }

                throw new IllegalArgumentException(
                        "Invalid unified diff hunk: " + line
                );
            }

            if (line.startsWith("diff --git ")) {

                flushCurrent(
                        result,
                        currentOldPath,
                        currentNewPath,
                        currentDeleted,
                        currentRanges
                );

                currentOldPath = null;
                currentNewPath = null;
                currentDeleted = false;
                currentRanges = new ArrayList<>();

            } else if (line.startsWith("deleted file mode")) {

                currentDeleted = true;

            } else if (line.startsWith("rename from ")) {

                currentOldPath =
                        line.substring("rename from ".length());

            } else if (line.startsWith("rename to ")) {

                currentNewPath =
                        line.substring("rename to ".length());

            } else if (line.startsWith("--- ")) {

                String raw = line.substring(4).trim();

                currentOldPath = "/dev/null".equals(raw)
                        ? null : stripPrefix(raw, "a/");

            } else if (line.startsWith("+++ ")) {

                String raw = line.substring(4).trim();

                currentNewPath = "/dev/null".equals(raw)
                        ? null : stripPrefix(raw, "b/");

            } else if (line.startsWith("@@ ")) {

                Matcher matcher =
                        HUNK_HEADER_PATTERN.matcher(line);

                if (matcher.find()) {

                    int oldStart =
                            Integer.parseInt(matcher.group(1));

                    oldRemaining = matcher.group(2) != null
                            ? Integer.parseInt(matcher.group(2))
                            : 1;

                    newRemaining = matcher.group(4) != null
                            ? Integer.parseInt(matcher.group(4))
                            : 1;

                    // NEW: Hunk insertion -U0 bắt đầu sau oldStart
                    oldLine = oldRemaining == 0
                            ? oldStart + 1
                            : oldStart;
                }
            }
        }

        if (oldRemaining != 0 || newRemaining != 0) {
            throw new IllegalArgumentException(
                    "Incomplete unified diff hunk"
            );
        }

        flushCurrent(
                result,
                currentOldPath,
                currentNewPath,
                currentDeleted,
                currentRanges
        );

        return result;
    }

    private static void flushCurrent(
            Map<String, FileDiff> result,
            String oldPath,
            String newPath,
            boolean deleted,
            List<LineRange> ranges
    ) {
        String key = oldPath != null ? oldPath : newPath;

        if (key != null) {
            result.put(
                    key,
                    new FileDiff(
                            oldPath,
                            newPath,
                            deleted,
                            List.copyOf(ranges)
                    )
            );
        }
    }

    private static String stripPrefix(String path, String prefix) {
        return path.startsWith(prefix) ? path.substring(prefix.length()) : path;
    }
}