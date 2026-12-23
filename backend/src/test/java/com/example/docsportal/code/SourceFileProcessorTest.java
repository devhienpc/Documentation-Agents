package com.example.docsportal.code;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SourceFileProcessorTest {

    @TempDir
    Path root;

    private static final long MAX_SIZE = 524288L;
    private static final int PROBE = 8192;

    @Test
    void testFileSizeBoundary() throws Exception {

        for (int size : new int[]{524287, 524288}) {

            Path file = root.resolve(size + ".txt");

            Files.writeString(file, "a".repeat(size));

            var result = SourceFileProcessor.readAndNormalize(
                    root, file, MAX_SIZE, PROBE
            );

            assertEquals(size, result.content().length());

            System.out.println("PASS: " + size + " bytes");
        }

        Path large = root.resolve("large.txt");

        Files.writeString(large, "a".repeat(524289));

        var ex = assertThrows(
                SourceFileProcessor.SkippedFileException.class,
                () -> SourceFileProcessor.readAndNormalize(
                        root, large, MAX_SIZE, PROBE
                )
        );

        assertEquals("LARGE_FILE", ex.getReason());

        System.out.println("PASS: LARGE_FILE");
    }

    @Test
    void testBinaryFile() throws Exception {

        Path file = root.resolve("binary.dat");

        Files.write(file, new byte[]{65, 66, 0, 67});

        var ex = assertThrows(
                SourceFileProcessor.SkippedFileException.class,
                () -> SourceFileProcessor.readAndNormalize(
                        root, file, MAX_SIZE, PROBE
                )
        );

        assertEquals("BINARY_FILE", ex.getReason());

        System.out.println("PASS: BINARY_FILE");
    }

    @Test
    void testInvalidUtf8() throws Exception {

        Path file = root.resolve("invalid.txt");

        Files.write(file, new byte[]{
                (byte) 0xC3, (byte) 0x28
        });

        var ex = assertThrows(
                SourceFileProcessor.SkippedFileException.class,
                () -> SourceFileProcessor.readAndNormalize(
                        root, file, MAX_SIZE, PROBE
                )
        );

        assertEquals("BINARY_FILE", ex.getReason());

        System.out.println("PASS: Invalid UTF-8");
    }

    @Test
    void testLineCounting() throws Exception {

        Path file = root.resolve("lines.txt");

        Files.writeString(file, "line1\r\n\r\nline3\r\n");

        var result = SourceFileProcessor.readAndNormalize(
                root, file, MAX_SIZE, PROBE
        );

        assertEquals(3, result.totalLines());
        assertEquals("line1\n\nline3\n", result.content());

        assertEquals(0, SourceFileProcessor.countLines(""));
        assertEquals(1, SourceFileProcessor.countLines("a\n"));
        assertEquals(2, SourceFileProcessor.countLines("a\nb"));

        System.out.println("PASS: Line counting");
    }

    @Test
    void testRepositoryProcessing() throws Exception {

        Files.writeString(root.resolve("normal.js"), "const a = 1;\n");

        Files.writeString(
                root.resolve("large.txt"),
                "a".repeat(524289)
        );

        Files.write(
                root.resolve("binary.dat"),
                new byte[]{65, 0, 66}
        );

        Files.write(root.resolve("image.png"), new byte[]{1, 2});

        var result = SourceFileProcessor.processRepository(
                root, MAX_SIZE, PROBE
        );

        assertEquals(4, result.totalFilesSeen());
        assertEquals(1, result.parsedFiles().size());
        assertEquals(1, result.skippedLargeCount());
        assertEquals(2, result.skippedBinaryCount());
        assertEquals(0, result.skippedIgnoredCount());
        assertEquals(0, result.failedCount());

        System.out.println("PASS: Repository processing");
        System.out.println("Elapsed: " + result.elapsedMs() + " ms");
    }
}
