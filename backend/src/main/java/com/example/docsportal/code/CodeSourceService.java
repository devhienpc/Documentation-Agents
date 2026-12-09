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
import java.util.Arrays;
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

    @Autowired
    public CodeSourceService(
            @Value("${code.cache-dir:./cache/repos}") String cacheDir,
            SourceFileRepository sourceFileRepository,
            @Value("${code.sample-repo-dir:mock-2.1/sample-repo}") String sampleRepoDir
    ) {
        this.cacheBaseDir = Path.of(cacheDir);
        this.sourceFileRepository = sourceFileRepository;
        this.sampleRepoDir = sampleRepoDir;
    }

    public CodeSourceService(String cacheDir, SourceFileRepository sourceFileRepository) {
        this(cacheDir, sourceFileRepository, "mock-2.1/sample-repo");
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

    public void syncRepository(Long projectId, String repoUrl, String commitSha) {
        Path tempCloneDir = null;
        try {
            Files.createDirectories(cacheBaseDir);
            String safeCommit = sanitizeCommitFolder(commitSha);
            tempCloneDir = Files.createTempDirectory(cacheBaseDir, "clone-" + safeCommit + "-");

            // Clone tạm vào thư mục riêng rồi checkout đúng commit_sha
            runCommand(List.of("git", "clone", "--no-checkout", repoUrl, tempCloneDir.toString()));
            runCommand(List.of("git", "-C", tempCloneDir.toString(), "checkout", commitSha));

            if (projectId != null) {
                saveDirectoryToDb(projectId, commitSha, tempCloneDir);
            }
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(
                        "Lỗi tải/checkout mã nguồn cho repo=" + repoUrl + ", commit=" + commitSha,
                        ex
                );
            }
            Path fallbackDir = resolveSampleRepoDir();
            if (projectId != null && fallbackDir != null) {
                log.warn("Không clone được repo '{}' tại commit '{}', dùng mã nguồn mẫu tại '{}': {}",
                        repoUrl, commitSha, fallbackDir.toAbsolutePath(), ex.getMessage());
                try {
                    saveDirectoryToDb(projectId, commitSha, fallbackDir);
                    return;
                } catch (IOException fallbackEx) {
                    throw new IllegalStateException("Lỗi nạp mã nguồn mẫu vào source_files", fallbackEx);
                }
            }
            throw new IllegalStateException(
                    "Lỗi tải/checkout mã nguồn cho repo=" + repoUrl + ", commit=" + commitSha,
                    ex
            );
        } finally {
            // Luôn xóa bản clone tạm sau khi xử lý xong hoặc khi có lỗi
            SourceFileProcessor.deleteTempDirQuietly(tempCloneDir);
        }
    }

    private void saveDirectoryToDb(Long projectId, String commitSha, Path rootDir) throws IOException {
        try (Stream<Path> walk = Files.walk(rootDir)) {
            List<Path> files = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> !SourceFileProcessor.isSkippedPath(rootDir, p))
                    .toList();

            for (Path file : files) {
                try {
                    SourceFileProcessor.ParsedSourceFile parsed =
                            SourceFileProcessor.readAndNormalize(rootDir, file);
                    sourceFileRepository.upsert(
                            projectId,
                            commitSha,
                            parsed.filePath(),
                            parsed.content(),
                            parsed.totalLines()
                    );
                } catch (IOException ignored) {
                    // Bỏ qua file không đọc được dạng UTF-8
                }
            }
        }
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
            String[] lines = parsed.content().split("\n", -1);
            int safeStart = Math.max(1, Math.min(startLine, total));
            int safeEnd = Math.max(safeStart, Math.min(endLine, total));
            return String.join("\n", Arrays.asList(lines).subList(safeStart - 1, safeEnd));
        } catch (IOException ex) {
            throw new IllegalStateException("Lỗi đọc file: " + filePath, ex);
        }
    }
    private String sanitizeCommitFolder(String commitSha) {
        return commitSha.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private void runCommand(List<String> command) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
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
            throw new IOException("Lệnh git quá thời gian cho phép: " + String.join(" ", command));
        }

        if (process.exitValue() != 0) {
            throw new IOException(
                    "Lệnh git thất bại (" + process.exitValue() + "): " + String.join(" ", command) + "\n" + output
            );
        }
    }
}
