package com.example.docsportal.drift;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.*;

class DriftIncrementalIngestionIntegrationTest
        extends DriftRealFixture {

    @Autowired
    private DriftIncrementalIngestionService incrementalService;

    private void update() throws Exception {
        incrementalService.updateDocument(
                projectId, BASE, HEAD, DOC_ID, headResult
        );
    }

    @Test
    void shouldUpdateDocumentMarkdown() throws Exception {

        update();

        String content = markdown(DOC_ID);

        assertNotNull(content);
        assertTrue(content.contains("1d"));
        assertFalse(content.contains("7d"));
    }

    @Test
    void shouldUpdateDocumentSpecs() throws Exception {

        update();

        var expected = headResult.documents().stream()
                .filter(doc -> DOC_ID.equals(doc.docId()))
                .findFirst()
                .orElseThrow()
                .specs()
                .stream()
                .map(s -> s.key() + "=" + s.value())
                .sorted()
                .toList();

        var actual = jdbcTemplate.query("""
                SELECT s.spec_key, s.spec_value
                FROM doc_specs s
                JOIN documents d ON d.id = s.document_id
                WHERE d.project_id = ?
                  AND d.doc_id = ?
                """,
                (rs, n) -> rs.getString(1)
                        + "=" + rs.getString(2),
                projectId, DOC_ID
        ).stream().sorted().toList();

        assertEquals(expected, actual);
    }

    @Test
    void shouldPreserveOtherDocuments() throws Exception {

        String sql = """
                SELECT doc_id, title, path, markdown,
                       mermaid_diagram, source_node_ids,
                       source_commit_sha, is_stale, stale_reason
                FROM documents
                WHERE project_id = ?
                  AND doc_id <> ?
                ORDER BY id
                """;

        var before = jdbcTemplate.queryForList(
                sql, projectId, DOC_ID
        );

        update();

        var after = jdbcTemplate.queryForList(
                sql, projectId, DOC_ID
        );

        assertEquals(before, after);
        assertEquals(189, count("documents"));
    }

    @Test
    void shouldPreserveCodeMapAndNodeCalls() throws Exception {

        int nodes = count("code_map_nodes");
        int calls = count("node_calls");

        update();

        assertEquals(nodes, count("code_map_nodes"));
        assertEquals(calls, count("node_calls"));
    }

    @Test
    void shouldPreserveSourceNodeMappings() throws Exception {

        var before = mappings(BASE);

        update();

        assertEquals(before, mappings(BASE));

        Integer total = jdbcTemplate.queryForObject("""
                SELECT JSON_LENGTH(source_node_ids)
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """, Integer.class, projectId, DOC_ID);

        assertEquals(1, total);
    }

    @Test
    void shouldNotAdvanceProjectCommit() throws Exception {

        update();

        String sha = jdbcTemplate.queryForObject("""
                SELECT latest_commit_sha
                FROM projects WHERE id = ?
                """, String.class, projectId);

        assertEquals(BASE, sha);
    }

    @Test
    void shouldRejectWrongBaseCommit() {

        assertThrows(IllegalStateException.class, () ->
                incrementalService.updateDocument(
                        projectId,
                        "0".repeat(40),
                        HEAD,
                        DOC_ID,
                        headResult
                )
        );
    }

    @Test
    void shouldRejectWrongHeadCommit() {

        assertThrows(IllegalArgumentException.class, () ->
                incrementalService.updateDocument(
                        projectId,
                        BASE,
                        "0".repeat(40),
                        DOC_ID,
                        headResult
                )
        );
    }

    @Test
    void shouldUpdateDocumentSourceCommit() throws Exception {

        update();

        String sha = jdbcTemplate.queryForObject("""
                SELECT source_commit_sha
                FROM documents
                WHERE project_id = ?
                  AND doc_id = ?
                """, String.class, projectId, DOC_ID);

        assertEquals(HEAD, sha);
    }

    @Test
    void shouldUpdateBatchAndPreserveOverview()
            throws Exception {

        String overviewBefore = markdown("doc_overview");

        incrementalService.updateDocuments(
                projectId, BASE, HEAD, headResult
        );

        Integer updated = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM documents
                WHERE project_id = ?
                  AND source_commit_sha = ?
                """, Integer.class, projectId, HEAD);

        assertEquals(4, updated);
        assertEquals(189, count("documents"));

        assertEquals(
                overviewBefore,
                markdown("doc_overview")
        );

        assertTrue(markdown(DOC_ID).contains("1d"));
    }
}