package com.example.docsportal.code;

import com.example.docsportal.code.GitDiffParser.FileDiff;
import com.example.docsportal.code.GitDiffParser.LineRange;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Service
public class DriftAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(DriftAnalysisService.class);
    private static final long GIT_TIMEOUT_SECONDS = 120;
    public static final int DEFAULT_MAX_DIFF_OUTPUT_CHARS = 5_000_000;
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Path cacheBaseDir;
    private final int maxDiffOutputChars;

    @Autowired
    public DriftAnalysisService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${code.cache-dir:./cache/repos}") String cacheDir,
            @Value("${drift.max-diff-output-chars:5000000}") int maxDiffOutputChars
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.cacheBaseDir = Path.of(cacheDir);
        this.maxDiffOutputChars = maxDiffOutputChars > 0 ? maxDiffOutputChars : DEFAULT_MAX_DIFF_OUTPUT_CHARS;
    }

    public DriftAnalysisService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            String cacheDir
    ) {
        this(jdbcTemplate, objectMapper, cacheDir, DEFAULT_MAX_DIFF_OUTPUT_CHARS);
    }

    public record AffectedNodeInfo(
            long id,
            String nodeId,
            String name,
            String filePath,
            int startLine,
            int endLine,
            String reason
    ) {}

    public record DriftResult(
            long projectId,
            String baseCommitSha,
            String headCommitSha,
            List<AffectedNodeInfo> affectedNodes,
            List<String> affectedDocIds,
            List<String> changedFiles,
            String diff
    ) {
        public DriftResult(
                long projectId,
                String baseCommitSha,
                String headCommitSha,
                List<AffectedNodeInfo> affectedNodes,
                List<String> affectedDocIds
        ) {
            this(
                    projectId,
                    baseCommitSha,
                    headCommitSha,
                    affectedNodes,
                    affectedDocIds,
                    List.of(),
                    ""
            );
        }
    }

    private record CodeMapNodeRow(
            long id,
            String nodeId,
            String name,
            String filePath,
            int startLine,
            int endLine
    ) {}

    private record DocumentNodeRef(
            String docId,
            String sourceNodeIdsJson
    ) {}

    public DriftResult analyzeDrift(
            long projectId,
            String owner,
            String repo,
            String baseSha,
            String caseSha
    ) {
        if (owner == null
                || !owner.matches("[a-zA-Z0-9-]{1,39}")) {
            throw new IllegalArgumentException(
                    "Invalid GitHub owner"
            );
        }

        if (repo == null
                || !repo.matches("[a-zA-Z0-9_.-]{1,100}")
                || repo.equals(".")
                || repo.equals("..")) {
            throw new IllegalArgumentException(
                    "Invalid GitHub repository"
            );
        }

        if (baseSha == null
                || !baseSha.matches("[0-9a-fA-F]{40}")
                || caseSha == null
                || !caseSha.matches("[0-9a-fA-F]{40}")) {
            throw new IllegalArgumentException(
                    "Commit SHA must contain 40 hexadecimal characters"
            );
        }

        String repoUrl = "https://github.com/"
                + owner + "/" + repo + ".git";

        return analyzeDrift(
                projectId,
                repoUrl,
                baseSha.toLowerCase(java.util.Locale.ROOT),
                caseSha.toLowerCase(java.util.Locale.ROOT)
        );
    }

    public DriftResult analyzeDrift(
            long projectId,
            String repoUrl,
            String baseCommitSha,
            String headCommitSha
    ) {
        validateBaseSnapshot(projectId, baseCommitSha);

        String diffOutput = runGitDiffU0(
                repoUrl, baseCommitSha, headCommitSha
        );

        Map<String, FileDiff> fileDiffs =
                GitDiffParser.parseUnifiedDiff(diffOutput);
        Set<String> changedFileSet = new LinkedHashSet<>();

        for (FileDiff fileDiff : fileDiffs.values()) {
            if (fileDiff.oldPath() != null) {
                changedFileSet.add(fileDiff.oldPath());
            }

            if (fileDiff.newPath() != null) {
                changedFileSet.add(fileDiff.newPath());
            }
        }

        List<String> changedFiles = List.copyOf(changedFileSet);

        List<CodeMapNodeRow> nodes =
                findCodeMapNodesByCommit(projectId, baseCommitSha);
        Set<String> affectedNodeIdSet = new LinkedHashSet<>();
        List<AffectedNodeInfo> affectedNodes = new ArrayList<>();

        for (CodeMapNodeRow node : nodes) {
            String normalizedNodePath = normalizePath(node.filePath());
            FileDiff diff = fileDiffs.get(normalizedNodePath);
            if (diff == null|| diff.added()) {
                continue;
            }

            if (diff.deleted() || diff.renamed()) {
                affectedNodeIdSet.add(node.nodeId());
                affectedNodes.add(new AffectedNodeInfo(
                        node.id(),
                        node.nodeId(),
                        node.name(),
                        node.filePath(),
                        node.startLine(),
                        node.endLine(),
                        diff.deleted() ? "FILE_DELETED" : "FILE_RENAMED"
                ));
                continue;
            }

            for (LineRange range : diff.oldLineRanges()) {
                if (range.overlaps(node.startLine(), node.endLine())) {
                    affectedNodeIdSet.add(node.nodeId());
                    affectedNodes.add(new AffectedNodeInfo(
                            node.id(),
                            node.nodeId(),
                            node.name(),
                            node.filePath(),
                            node.startLine(),
                            node.endLine(),
                            "LINE_OVERLAP[" + range.startLine() + "-" + range.endLine() + "]"
                    ));
                    break;
                }
            }
        }

        List<String> affectedDocIds = findAffectedDocIds(
                projectId,
                baseCommitSha,
                affectedNodeIdSet
        );
        log.info(
                "Drift analysis | projectId={} | base={} | head={} | affectedNodes={} | affectedDocs={}",
                projectId, baseCommitSha, headCommitSha, affectedNodes.size(), affectedDocIds.size()
        );

        return new DriftResult(
                projectId,
                baseCommitSha,
                headCommitSha,
                List.copyOf(affectedNodes),
                affectedDocIds,
                changedFiles,
                diffOutput
        );
    }

    private String runGitDiffU0(String repoUrl, String baseCommitSha, String headCommitSha) {
        Path tempRepoDir = null;
        try {
            Files.createDirectories(cacheBaseDir);
            tempRepoDir = Files.createTempDirectory(cacheBaseDir, "diff-");

            // Clone đầy đủ lịch sử cần thiết để so sánh 2 commit
            runCommand(List.of("git", "clone", repoUrl, tempRepoDir.toString()), repoUrl, null);
            String diffOutput = runCommandWithOutput(
                    List.of(
                            "git", "-C", tempRepoDir.toString(),
                            "diff", "-U0", "-M",
                            baseCommitSha, headCommitSha, "--"
                    ),
                    repoUrl,
                    headCommitSha,
                    maxDiffOutputChars
            );
            return diffOutput;
        } catch (DriftDiffException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw DriftDiffException.githubUnavailable(
                    "Quá trình lấy git diff bị gián đoạn.",
                    ex
            );
        } catch (IOException ex) {
            throw GitErrorClassifier.classify(ex.getMessage(), repoUrl, headCommitSha, ex);
        } finally {
            SourceFileProcessor.deleteTempDirQuietly(tempRepoDir);
        }
    }


    private List<CodeMapNodeRow> findCodeMapNodesByCommit(
            long projectId,
            String commitSha
    ) {
        String sql = """
            SELECT id, node_id, name, file_path,
                   start_line, end_line
            FROM code_map_node_snapshots
            WHERE project_id = ?
              AND commit_sha = ?
            ORDER BY id ASC
            """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new CodeMapNodeRow(
                        rs.getLong("id"),
                        rs.getString("node_id"),
                        rs.getString("name"),
                        rs.getString("file_path"),
                        rs.getInt("start_line"),
                        rs.getInt("end_line")
                ),
                projectId,
                commitSha
        );
    }


    private List<String> findAffectedDocIds(
            long projectId,
            String commitSha,
            Set<String> affectedNodeIds
    ) {
        if (affectedNodeIds.isEmpty()) {
            return List.of();
        }

        String sql = """
            SELECT DISTINCT doc_id
            FROM doc_source_nodes
            WHERE project_id = ?
              AND commit_sha = ?
              AND node_id = ?
            ORDER BY doc_id ASC
            """;

        Set<String> result = new LinkedHashSet<>();

        for (String nodeId : affectedNodeIds) {
            List<String> docIds = jdbcTemplate.query(
                    sql,
                    (rs, rowNum) -> rs.getString("doc_id"),
                    projectId,
                    commitSha,
                    nodeId
            );

            result.addAll(docIds);
        }

        return List.copyOf(result);
    }

    private List<String> parseNodeIdsJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
            return parsed == null ? List.of() : parsed;
        } catch (Exception ex) {
            log.warn("Không parse được source_node_ids JSON: {}", json);
            return List.of();
        }
    }

    private String normalizePath(String path) {
        if (path == null) {
            return "";
        }
        return path.replace('\\', '/').replaceAll("^/+", "");
    }

    private void runCommand(List<String> command, String repoUrl, String commitSha)
            throws IOException, InterruptedException {
        runCommandWithOutput(command, repoUrl, commitSha, 0);
    }

    private String runCommandWithOutput(
            List<String> command,
            String repoUrl,
            String commitSha,
            int maxOutputChars
    ) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        // Tránh git treo chờ nhập username/password khi repo hoặc fork không công khai
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        boolean truncated = false;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[8192];
            int n;
            while ((n = reader.read(buf)) != -1) {
                if (maxOutputChars > 0 && output.length() + n > maxOutputChars) {
                    truncated = true;
                    process.destroyForcibly();
                    break;
                }
                output.append(buf, 0, n);
            }
        }

        if (truncated) {
            process.waitFor(5, TimeUnit.SECONDS);
            throw DriftDiffException.diffTruncated(maxOutputChars);
        }

        if (!process.waitFor(GIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw GitErrorClassifier.classifyTimeout(repoUrl, commitSha, null);
        }

        if (process.exitValue() != 0) {
            throw GitErrorClassifier.classify(output.toString(), repoUrl, commitSha, null);
        }
        return output.toString();
    }

    private void validateBaseSnapshot(
            long projectId,
            String commitSha
    ) {
        String sql = """
            SELECT COUNT(*)
            FROM code_map_node_snapshots
            WHERE project_id = ?
              AND commit_sha = ?
            """;

        Integer count = jdbcTemplate.queryForObject(
                sql,
                Integer.class,
                projectId,
                commitSha
        );

        if (count == null || count == 0) {
            throw new IllegalStateException(
                    "Không tìm thấy code_map snapshot của commit: "
                            + commitSha
            );
        }
    }
}