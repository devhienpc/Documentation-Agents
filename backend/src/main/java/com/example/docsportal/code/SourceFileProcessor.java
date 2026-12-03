package com.example.docsportal.code;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Stream;

public final class SourceFileProcessor {

    private static final Set<String> IGNORED_DIRS = Set.of(
            ".git", "node_modules", "target", "build", "dist", ".idea", ".vscode"
    );

    private static final Set<String> BINARY_EXTS = Set.of(
            ".png", ".jpg", ".jpeg", ".gif", ".webp", ".ico", ".bmp",
            ".pdf", ".zip", ".tar", ".gz", ".7z", ".rar",
            ".jar", ".war", ".class", ".exe", ".dll", ".so", ".dylib",
            ".woff", ".woff2", ".ttf", ".eot", ".mp3", ".mp4", ".avi", ".mov"
    );

    private SourceFileProcessor() {
    }

    public record ParsedSourceFile(String filePath, String content, int totalLines) {
    }

    public static String normalizeLineEndings(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\r\n", "\n").replace("\r", "\n");
    }

    public static int countLines(String normalizedLfContent) {
        if (normalizedLfContent == null || normalizedLfContent.isEmpty()) {
            return 0;
        }
        return normalizedLfContent.split("\n", -1).length;
    }

    public static ParsedSourceFile readAndNormalize(Path repoRoot, Path file) throws IOException {
        String relPath = repoRoot.relativize(file).toString().replace('\\', '/');
        byte[] bytes = Files.readAllBytes(file);

        String decoded;
        try {
            decoded = StandardCharsets.UTF_8.newDecoder()
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (MalformedInputException ex) {
            throw new IOException("File không phải UTF-8 hoặc là file nhị phân: " + relPath, ex);
        }

        String normalized = normalizeLineEndings(decoded);
        int totalLines = countLines(normalized);
        return new ParsedSourceFile(relPath, normalized, totalLines);
    }

    public static boolean isSkippedPath(Path repoRoot, Path path) {
        Path rel = repoRoot.relativize(path);
        for (Path part : rel) {
            if (IGNORED_DIRS.contains(part.toString())) {
                return true;
            }
        }
        if (Files.isRegularFile(path)) {
            String fileName = path.getFileName().toString().toLowerCase();
            for (String ext : BINARY_EXTS) {
                if (fileName.endsWith(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static void deleteTempDirQuietly(Path tempDir) {
        if (tempDir == null || !Files.exists(tempDir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(tempDir)) {
            walk.sorted(Comparator.reverseOrder())
                    .forEach(p -> {
                        try {
                            Files.deleteIfExists(p);
                        } catch (IOException ignored) {
                        }
                    });
        } catch (IOException ignored) {
        }
    }
}