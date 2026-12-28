package com.example.docsportal.code;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import com.example.docsportal.domain.SourceFileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Service tải và cache mã nguồn gốc theo commit_sha để phục vụ trích dẫn và kiểm tra drift.
 */
@Service
public class CodeSourceService {

    private static final Logger log = LoggerFactory.getLogger(CodeSourceService.class);
    private static final long GIT_TIMEOUT_SECONDS = 120;

    private final Path cacheBaseDir;
    private final SourceFileRepository sourceFileRepository;
    private final String sampleRepoDir;
    private final CodeSyncProperties syncProperties;

    @Autowired
    public CodeSourceService(
            @Value("${code.cache-dir:./cache/repos}") String cacheDir,
            SourceFileRepository sourceFileRepository,
            @Value("${code.sample-repo-dir:mock-2.1/sample-repo}") String sampleRepoDir,
            @Autowired(required = false) CodeSyncProperties syncProperties
    ) {
        this.cacheBaseDir = Path.of(cacheDir);
        this.sourceFileRepository = sourceFileRepository;
        this.sampleRepoDir = sampleRepoDir;
        this.syncProperties = syncProperties != null
                ? syncProperties
                : new CodeSyncProperties(
                SourceFileProcessor.DEFAULT_MAX_FILE_SIZE_BYTES,
                SourceFileProcessor.DEFAULT_BINARY_PROBE_BYTES,
                List.of()
        );
    }

    public CodeSourceService(String cacheDir, SourceFileRepository sourceFileRepository) {
        this(cacheDir, sourceFileRepository, "mock-2.1/sample-repo", null);
    }
    /**
     * Tải hoặc cập nhật mã nguồn repository tại đúng commit_sha vào thư mục cache.
     *
     * @param repoUrl   URL repository
     * @param commitSha mã commit SHA
     */
    public void fetchSource(String repoUrl, String commitSha) {
        syncRepository(null, repoUrl, commitSha);
    }


    public void syncRepository(
            Long projectId,
            String repoUrl,
            String commitSha
    ) {
        if (repoUrl == null || repoUrl.isBlank()) {
            throw new IllegalArgumentException(
                    "repoUrl không được để trống"
            );
        }

        if (commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException(
                    "commitSha không được để trống"
            );
        }

        long startNs = System.nanoTime();
        Path tempCloneDir = null;

        try {
            Files.createDirectories(cacheBaseDir);

            String safeCommit = sanitizeCommitFolder(commitSha);

            tempCloneDir = Files.createTempDirectory(
                    cacheBaseDir,
                    "clone-" + safeCommit + "-"
            );

            runCommand(List.of(
                    "git",
                    "clone",
                    "--no-checkout",
                    repoUrl,
                    tempCloneDir.toString()
            ), repoUrl, null);

            runCommand(List.of(
                    "git",
                    "-C",
                    tempCloneDir.toString(),
                    "checkout",
                    "--detach",
                    commitSha
            ), repoUrl, commitSha);

            if (projectId != null) {
                saveDirectoryToDb(
                        projectId,
                        commitSha,
                        tempCloneDir
                );

                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(
                        System.nanoTime() - startNs
                );

                log.info(
                        "Hoàn tất sync commit '{}' cho projectId={} trong {} ms",
                        commitSha,
                        projectId,
                        elapsedMs
                );
            }

        } catch (DriftDiffException ex) {
            throw ex;

        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();

            throw DriftDiffException.githubUnavailable(
                    "Quá trình đồng bộ source code bị gián đoạn.",
                    ex
            );

        } catch (IOException ex) {
            throw GitErrorClassifier.classify(ex.getMessage(), repoUrl, commitSha, ex);

        } finally {
            SourceFileProcessor.deleteTempDirQuietly(tempCloneDir);
        }
    }



    private void saveDirectoryToDb(
            Long projectId,
            String commitSha,
            Path rootDir
    ) throws IOException {

        long stepStartNs = System.nanoTime();

        int totalFilesSeen = 0;
        int savedCount = 0;
        int ignoredSkipped = 0;
        int largeSkipped = 0;
        int binarySkipped = 0;
        int failedCount = 0;

        try (Stream<Path> walk = Files.walk(rootDir)) {
            List<Path> files = walk
                    .filter(p -> !SourceFileProcessor
                            .isSkippedDirectoryTree(rootDir, p))
                    .filter(Files::isRegularFile)
                    .toList();

            for (Path file : files) {
                totalFilesSeen++;

                if (SourceFileProcessor.isSkippedPath(rootDir, file)) {
                    ignoredSkipped++;
                    log.debug("Bỏ qua file theo bộ lọc: {}", file);
                    continue;
                }

                try {
                    SourceFileProcessor.ParsedSourceFile parsed =
                            SourceFileProcessor.readAndNormalize(
                                    rootDir,
                                    file,
                                    syncProperties.maxFileSizeBytes(),
                                    syncProperties.binaryProbeBytes()
                            );

                    sourceFileRepository.upsert(
                            projectId,
                            commitSha,
                            parsed.filePath(),
                            parsed.content(),
                            parsed.totalLines()
                    );

                    savedCount++;

                } catch (SourceFileProcessor.SkippedFileException ex) {
                    if ("LARGE_FILE".equals(ex.getReason())) {
                        largeSkipped++;
                    } else if ("BINARY_FILE".equals(ex.getReason())) {
                        binarySkipped++;
                    } else {
                        failedCount++;
                    }

                    log.debug("Bỏ qua file [{}]: {}",
                            ex.getReason(), ex.getMessage());

                } catch (IOException ex) {
                    failedCount++;
                    log.warn("Lỗi đọc file '{}': {}",
                            file, ex.getMessage());
                }
            }
        }

        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - stepStartNs
        );

        log.info(
                "Thống kê source_files | projectId={} | commit={} | " +
                        "elapsedMs={} | total={} | saved={} | ignored={} | " +
                        "large={} | binary={} | failed={}",
                projectId,
                commitSha,
                elapsedMs,
                totalFilesSeen,
                savedCount,
                ignoredSkipped,
                largeSkipped,
                binarySkipped,
                failedCount
        );
    }

    private Path resolveSampleRepoDir() {
        if (sampleRepoDir == null || sampleRepoDir.isBlank()) {
            return null;
        }
        Path direct = Path.of(sampleRepoDir);
        if (Files.isDirectory(direct)) {
            return direct;
        }
        Path parentRelative = Path.of("..").resolve(sampleRepoDir).normalize();
        if (Files.isDirectory(parentRelative)) {
            return parentRelative;
        }
        return null;
    }

    /**
     * Đọc đoạn mã nguồn theo đường dẫn file và khoảng dòng.
     *
     * @param repoUrl   URL repository
     * @param commitSha mã commit SHA
     * @param filePath  đường dẫn file tương đối trong repo
     * @param startLine dòng bắt đầu (1-based)
     * @param endLine   dòng kết thúc (1-based)
     * @return nội dung mã nguồn trong khoảng dòng yêu cầu
     */
    public String readLines(String repoUrl, String commitSha, String filePath, int startLine, int endLine) {
        // TODO: Đọc file từ cache theo commit_sha và trả về các dòng [startLine..endLine]
        Path commitDir = cacheBaseDir.resolve(sanitizeCommitFolder(commitSha));
        String cleanRelPath = filePath.replace('\\', '/').replaceAll("^/+", "");
        Path targetFile = commitDir.resolve(cleanRelPath).normalize();

        if (!targetFile.startsWith(commitDir.normalize()) || !Files.isRegularFile(targetFile)) {
            throw new IllegalArgumentException("Không tìm thấy file trong cache: " + filePath);
        }

        try {
            SourceFileProcessor.ParsedSourceFile parsed = SourceFileProcessor.readAndNormalize(commitDir, targetFile);
            int total = parsed.totalLines();
            if (total == 0) {
                return "";
            }
            List<String> lines = parsed.content().lines().toList();

            int safeStart = Math.max(1, Math.min(startLine, total));
            int safeEnd = Math.max(safeStart, Math.min(endLine, total));

            return String.join("\n",
                    lines.subList(safeStart - 1, safeEnd));
        } catch (IOException ex) {
            throw new IllegalStateException("Lỗi đọc file: " + filePath, ex);
        }
    }
    private String sanitizeCommitFolder(String commitSha) {
        return commitSha.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private void runCommand(List<String> command, String repoUrl, String commitSha)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        // Tránh git treo chờ nhập username/password khi repo hoặc fork không công khai
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        }

        if (!process.waitFor(GIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw GitErrorClassifier.classifyTimeout(repoUrl, commitSha, null);
        }

        if (process.exitValue() != 0) {
            throw GitErrorClassifier.classify(output.toString(), repoUrl, commitSha, null);
        }
    }
}
