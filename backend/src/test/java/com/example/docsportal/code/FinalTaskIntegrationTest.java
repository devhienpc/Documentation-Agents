package com.example.docsportal.code;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class FinalTaskIntegrationTest {

    @Autowired
    CodeSourceService codeSourceService;

    @Autowired
    DriftAnalysisService driftAnalysisService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @TempDir
    Path tempDir;

    private static final long PROJECT_ID = 1L;

    private static final String REPO =
            "https://github.com/LeMinhSang2k5/TodoAppCloud.git";

    private static final String BASE =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String HEAD =
            "628fbd7ff4b92ebd343641278f05672ae73bf097";

    @Test
    void testSyncNewCommit() {

        long start = System.currentTimeMillis();

        codeSourceService.syncRepository(
                PROJECT_ID, REPO, HEAD
        );

        long elapsed = System.currentTimeMillis() - start;

        Integer totalLines = jdbcTemplate.queryForObject(
                """
                SELECT total_lines
                FROM source_files
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND file_path = ?
                """,
                Integer.class,
                PROJECT_ID,
                HEAD,
                "server/middleware/auth.js"
        );

        Integer totalFiles = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM source_files
                WHERE project_id = ?
                  AND commit_sha = ?
                """,
                Integer.class,
                PROJECT_ID,
                HEAD
        );

        assertEquals(31, totalLines);
        assertEquals(71, totalFiles);

        System.out.println("PASS: Source sync");
        System.out.println("Total files: " + totalFiles);
        System.out.println("Total lines: " + totalLines);
        System.out.println("Sync time: " + elapsed + " ms");
    }

    @Test
    void testRealDrift() {

        var result = driftAnalysisService.analyzeDrift(
                PROJECT_ID, REPO, BASE, HEAD
        );

        assertTrue(result.affectedNodes().stream()
                .anyMatch(node -> node.nodeId().equals(
                        "fn_server_middleware_auth_require_auth"
                )));

        assertTrue(result.affectedDocIds()
                .contains("doc_module_feature_auth"));

        System.out.println("PASS: Real drift");
        System.out.println("Affected nodes: "
                + result.affectedNodes().size());

        System.out.println("Affected docs: "
                + result.affectedDocIds().size());
    }

    @Test
    void testSameCommit() {

        var result = driftAnalysisService.analyzeDrift(
                PROJECT_ID, REPO, BASE, BASE
        );

        assertTrue(result.affectedNodes().isEmpty());
        assertTrue(result.affectedDocIds().isEmpty());

        System.out.println("PASS: Same commit");
    }

    @Test
    @Transactional
    void testAddedDeletedRenamedMapping() throws Exception {

        Path repo = Files.createDirectory(
                tempDir.resolve("test-repo")
        );

        git(repo, "init");
        git(repo, "config", "user.name", "Test User");
        git(repo, "config", "user.email", "test@example.com");

        Files.writeString(
                repo.resolve("delete.js"),
                "const deleted = 1;\n"
        );

        Files.writeString(
                repo.resolve("rename.js"),
                "const renamed = 2;\n"
        );

        Files.writeString(
                repo.resolve("unchanged.js"),
                "const unchanged = 3;\n"
        );

        git(repo, "add", ".");
        git(repo, "commit", "-m", "Base commit");

        String base = git(repo, "rev-parse", "HEAD").trim();

        // Tạo snapshot riêng cho commit kiểm thử.
        insertSnapshot(base, "test-delete", "delete.js");
        insertSnapshot(base, "test-rename", "rename.js");
        insertSnapshot(base, "test-unchanged", "unchanged.js");

        insertMapping(base, "test-doc-delete", "test-delete");
        insertMapping(base, "test-doc-rename", "test-rename");
        insertMapping(base, "test-doc-unchanged", "test-unchanged");

        // Thêm file.
        Files.writeString(
                repo.resolve("added.js"),
                "const added = 4;\n"
        );

        // Xóa file.
        git(repo, "rm", "delete.js");

        // Đổi tên file.
        git(repo, "mv", "rename.js", "renamed.js");

        git(repo, "add", ".");
        git(repo, "commit", "-m", "Add delete rename");

        String head = git(repo, "rev-parse", "HEAD").trim();

        var result = driftAnalysisService.analyzeDrift(
                PROJECT_ID,
                repo.toAbsolutePath().toString(),
                base,
                head
        );

        assertEquals(2, result.affectedNodes().size());

        assertTrue(result.affectedNodes().stream()
                .anyMatch(node ->
                        node.nodeId().equals("test-delete")
                                && node.reason().equals("FILE_DELETED")
                ));

        assertTrue(result.affectedNodes().stream()
                .anyMatch(node ->
                        node.nodeId().equals("test-rename")
                                && node.reason().equals("FILE_RENAMED")
                ));

        assertEquals(2, result.affectedDocIds().size());

        assertTrue(result.affectedDocIds()
                .contains("test-doc-delete"));

        assertTrue(result.affectedDocIds()
                .contains("test-doc-rename"));

        assertFalse(result.affectedDocIds()
                .contains("test-doc-unchanged"));

        assertFalse(result.affectedNodes().stream()
                .anyMatch(node ->
                        node.filePath().equals("added.js")
                ));

        System.out.println("PASS: Added mapping");
        System.out.println("PASS: Deleted mapping");
        System.out.println("PASS: Renamed mapping");
        System.out.println("PASS: Unchanged file");
    }

    private void insertSnapshot(
            String commit, String nodeId, String file
    ) {

        jdbcTemplate.update(
                """
                INSERT INTO code_map_node_snapshots
                (project_id, commit_sha, node_id,
                 name, file_path, start_line, end_line)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                PROJECT_ID,
                commit,
                nodeId,
                nodeId,
                file,
                1,
                1
        );
    }

    private void insertMapping(
            String commit, String docId, String nodeId
    ) {

        jdbcTemplate.update(
                """
                INSERT INTO doc_source_nodes
                (project_id, commit_sha, doc_id, node_id)
                VALUES (?, ?, ?, ?)
                """,
                PROJECT_ID,
                commit,
                docId,
                nodeId
        );
    }

    private String git(Path repo, String... args)
            throws Exception {

        var command = new java.util.ArrayList<String>();

        command.add("git");
        command.add("-C");
        command.add(repo.toAbsolutePath().toString());
        command.addAll(List.of(args));

        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start();

        String output = new String(
                process.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8
        );

        int exit = process.waitFor();

        assertEquals(0, exit, output);

        return output;
    }
}