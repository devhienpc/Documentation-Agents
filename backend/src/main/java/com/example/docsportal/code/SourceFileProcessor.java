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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SourceFileProcessor {
    public static final long DEFAULT_MAX_FILE_SIZE_BYTES = 524_288L;
    public static final int DEFAULT_BINARY_PROBE_BYTES = 8_192;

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
        return (int) normalizedLfContent.lines().count();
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
    public static ParsedSourceFile readAndNormalize(
            Path repoRoot,
            Path file,
            long maxFileSizeBytes,
            int binaryProbeBytes
    ) throws IOException {
        String relPath = repoRoot.relativize(file).toString().replace('\\', '/');

        long fileSize = Files.size(file);
        if (fileSize > maxFileSizeBytes) {
            throw new SkippedFileException(
                    "LARGE_FILE",
                    "File vượt quá dung lượng cho phép (" + fileSize + " > " + maxFileSizeBytes + " bytes): " + relPath
            );
        }

        if (hasNullByteInProbe(file, binaryProbeBytes)) {
            throw new SkippedFileException("BINARY_FILE", "File chứa byte null (nhị phân): " + relPath);
        }

        byte[] bytes = Files.readAllBytes(file);
        java.nio.charset.CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);

        String decoded;
        try {
            decoded = decoder.decode(ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException ex) {
            throw new SkippedFileException(
                    "BINARY_FILE",
                    "File không phải UTF-8 hợp lệ hoặc là file nhị phân: " + relPath,
                    ex
            );
        }

        String normalized = normalizeLineEndings(decoded);
        int totalLines = countLines(normalized);
        return new ParsedSourceFile(relPath, normalized, totalLines);
    }

    private static boolean hasNullByteInProbe(Path file, int probeLimit) throws IOException {
        int limit = Math.max(1, probeLimit);
        try (java.io.InputStream in = Files.newInputStream(file)) {
            byte[] probe = in.readNBytes(limit);
            for (byte b : probe) {
                if (b == 0x00) {
                    return true;
                }
            }
            return false;
        }
    }

    public static class SkippedFileException extends IOException {
        private final String reason;

        public SkippedFileException(String reason, String message) {
            super(message);
            this.reason = reason;
        }

        public SkippedFileException(String reason, String message, Throwable cause) {
            super(message, cause);
            this.reason = reason;
        }

        public String getReason() {
            return reason;
        }
    }

    public static boolean isSkippedPath(Path repoRoot, Path path) {
        Path rel = repoRoot.relativize(path);
        for (Path part : rel) {
            if (IGNORED_DIRS.contains(part.toString())) {
                return true;
            }
        }
        if (Files.isRegularFile(path)) {
            return hasBinaryExtension(path);
        }
        return false;
    }

    public static boolean hasBinaryExtension(Path file) {
        String fileName = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return BINARY_EXTS.stream().anyMatch(fileName::endsWith);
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

    public record SyncBatchResult(
            List<ParsedSourceFile> parsedFiles,
            int totalFilesSeen,
            int skippedIgnoredCount,
            int skippedLargeCount,
            int skippedBinaryCount,
            int failedCount,
            long elapsedMs
    ) {
    }


    public static SyncBatchResult processRepository(
            Path repoRoot,
            long maxFileSizeBytes,
            int binaryProbeBytes
    ) throws IOException {
        long startNs = System.nanoTime();
        List<ParsedSourceFile> parsedFiles = new ArrayList<>();
        int totalFilesSeen = 0;
        int skippedIgnoredCount = 0;
        int skippedLargeCount = 0;
        int skippedBinaryCount = 0;
        int failedCount = 0;

        if (repoRoot == null || !Files.exists(repoRoot)) {
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNs).toMillis();
            return new SyncBatchResult(List.of(), 0, 0, 0, 0, 0, elapsedMs);
        }

        try (Stream<Path> walk = Files.walk(repoRoot)) {
            List<Path> candidateFiles = walk
                    .filter(path -> !isSkippedDirectoryTree(repoRoot, path))
                    .filter(Files::isRegularFile)
                    .toList();

            for (Path file : candidateFiles) {
                totalFilesSeen++;

                if (isSkippedPath(repoRoot, file)) {
                    if (hasBinaryExtension(file)) {
                        skippedBinaryCount++;
                    } else {
                        skippedIgnoredCount++;
                    }
                    continue;
                }

                try {
                    ParsedSourceFile parsed = readAndNormalize(repoRoot, file, maxFileSizeBytes, binaryProbeBytes);
                    parsedFiles.add(parsed);
                } catch (SkippedFileException ex) {
                    if ("LARGE_FILE".equals(ex.getReason())) {
                        skippedLargeCount++;
                    } else if ("BINARY_FILE".equals(ex.getReason())) {
                        skippedBinaryCount++;
                    } else {
                        failedCount++;
                    }
                } catch (IOException ex) {
                    failedCount++;
                }
            }
        }

        long elapsedMs = Duration.ofNanos(System.nanoTime() - startNs).toMillis();
        return new SyncBatchResult(
                parsedFiles,
                totalFilesSeen,
                skippedIgnoredCount,
                skippedLargeCount,
                skippedBinaryCount,
                failedCount,
                elapsedMs
        );
    }


    public static boolean isSkippedDirectoryTree(Path repoRoot, Path path) {
        if (repoRoot.equals(path)) {
            return false;
        }
        Path rel = repoRoot.relativize(path);
        for (Path part : rel) {
            if (IGNORED_DIRS.contains(part.toString())) {
                return true;
            }
        }
        return false;
    }
}
