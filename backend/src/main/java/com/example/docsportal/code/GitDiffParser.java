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

        String[] lines = diffOutput.split("\n");
        for (String line : lines) {
            if (line.startsWith("diff --git ")) {
                flushCurrent(result, currentOldPath, currentNewPath, currentDeleted, currentRanges);
                currentOldPath = null;
                currentNewPath = null;
                currentDeleted = false;
                currentRanges = new ArrayList<>();
            } else if (line.startsWith("deleted file mode")) {
                currentDeleted = true;

            } else if (line.startsWith("rename from ")) {
                currentOldPath = line.substring("rename from ".length());

            } else if (line.startsWith("rename to ")) {
                currentNewPath = line.substring("rename to ".length());
            } else if (line.startsWith("--- ")) {
                String raw = line.substring(4).trim();
                currentOldPath = "/dev/null".equals(raw) ? null : stripPrefix(raw, "a/");
            } else if (line.startsWith("+++ ")) {
                String raw = line.substring(4).trim();
                currentNewPath = "/dev/null".equals(raw) ? null : stripPrefix(raw, "b/");
            } else if (line.startsWith("@@ ")) {
                Matcher matcher = HUNK_HEADER_PATTERN.matcher(line);
                if (matcher.find()) {
                    int oldStart = Integer.parseInt(matcher.group(1));
                    int oldCount = matcher.group(2) != null ? Integer.parseInt(matcher.group(2)) : 1;
                    if (oldCount == 0) {
                        currentRanges.add(new LineRange(oldStart, oldStart, true));
                    } else {
                        int oldEnd = oldStart + oldCount - 1;
                        currentRanges.add(new LineRange(oldStart, oldEnd, false));
                    }
                }
            }
        }

        flushCurrent(result, currentOldPath, currentNewPath, currentDeleted, currentRanges);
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