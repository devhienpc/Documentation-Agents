package com.example.docsportal.drift;

import com.example.docsportal.code.CodeSourceService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DriftSourceSnapshotIntegrationTest
        extends DriftRealFixture {

    @Autowired
    private DriftSourceSyncService sourceService;

    @Autowired
    private DriftSnapshotService snapshotService;

    @Autowired
    private CodeSourceService codeSourceService;

    @Test
    void shouldSyncD01SourceAndPreserveBase()
            throws Exception {

        codeSourceService.syncRepository(
                projectId,
                "https://github.com/NhuPhuc205/TodoAppCloud.git",
                BASE
        );

        int baseFiles = count("source_files", BASE);

        assertTrue(baseFiles > 0);

        int total = sourceService.syncSource(
                projectId,
                OWNER,
                REPO,
                HEAD,
                List.of(AUTH_FILE)
        );

        String oldContent = getSource(BASE);
        String newContent = getSource(HEAD);

        assertTrue(oldContent.contains("\"7d\""));
        assertTrue(newContent.contains("\"1d\""));

        assertEquals(
                oldContent.replace("\"7d\"", "\"1d\""),
                newContent
        );

        assertEquals(baseFiles, total);

        assertEquals(
                baseFiles,
                count("source_files", BASE)
        );

        assertEquals(
                baseFiles,
                count("source_files", HEAD)
        );
    }

    @Test
    void shouldCopyD01Snapshot() {

        int baseNodes = count(
                "code_map_node_snapshots", BASE
        );

        int baseMappings = count(
                "doc_source_nodes", BASE
        );

        int callsBefore = count("node_calls");

        assertEquals(188, baseNodes);
        assertTrue(baseMappings > 0);

        var result = snapshotService.copyUnchangedStructure(
                projectId, BASE, HEAD
        );

        assertEquals(baseNodes, result.totalNodes());
        assertEquals(baseMappings, result.totalMappings());

        assertEquals(baseNodes, count(
                "code_map_node_snapshots", HEAD
        ));

        assertEquals(baseMappings, count(
                "doc_source_nodes", HEAD
        ));

        assertEquals(mappings(BASE), mappings(HEAD));

        assertEquals(189, count("documents"));
        assertEquals(callsBefore, count("node_calls"));
    }

    @Test
    void shouldRejectInvalidHeadSha() {

        assertThrows(IllegalArgumentException.class, () ->
                sourceService.syncSource(
                        projectId,
                        OWNER,
                        REPO,
                        "invalid-sha",
                        List.of(AUTH_FILE)
                )
        );
    }

    @Test
    void shouldRejectEmptyChangedFiles() {

        assertThrows(IllegalArgumentException.class, () ->
                sourceService.syncSource(
                        projectId,
                        OWNER,
                        REPO,
                        HEAD,
                        List.of()
                )
        );
    }

    @Test
    void shouldRejectWrongBaseCommit() {

        assertThrows(IllegalStateException.class, () ->
                snapshotService.copyUnchangedStructure(
                        projectId,
                        "a".repeat(40),
                        HEAD
                )
        );
    }

    @Test
    void shouldRejectSameCommit() {

        assertThrows(IllegalArgumentException.class, () ->
                snapshotService.copyUnchangedStructure(
                        projectId, BASE, BASE
                )
        );
    }

    @Test
    void shouldValidateD01UnchangedStructure() {

        assertDoesNotThrow(() ->
                snapshotService.validateUnchangedStructure(
                        projectId,
                        BASE,
                        DOC_ID,
                        List.of(AUTH_FILE),
                        headResult
                )
        );
    }

    @Test
    void shouldValidateAllUpdatedDocuments() {

        assertDoesNotThrow(() ->
                snapshotService.validateUpdatedDocuments(
                        projectId,
                        BASE,
                        List.of(AUTH_FILE),
                        headResult
                )
        );
    }

    private String getSource(String sha) {

        return jdbcTemplate.queryForObject("""
                SELECT content FROM source_files
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND file_path = ?
                """,
                String.class,
                projectId,
                sha,
                AUTH_FILE
        );
    }
}