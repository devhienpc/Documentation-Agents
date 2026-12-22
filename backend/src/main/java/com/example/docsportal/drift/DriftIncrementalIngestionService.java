
package com.example.docsportal.drift;

import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;

@Service
public class DriftIncrementalIngestionService {

    private final IngestionRepository ingestionRepository;
    private final DriftAlertRepository driftAlertRepository;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public DriftIncrementalIngestionService(
            IngestionRepository ingestionRepository,
            DriftAlertRepository driftAlertRepository,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper
    ) {
        this.ingestionRepository = ingestionRepository;
        this.driftAlertRepository = driftAlertRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateDocument(
            long projectId,
            String baseSha,
            String headSha,
            String docId,
            JobResult result
    ) throws Exception {

        if (result == null
                || headSha == null
                || !headSha.equalsIgnoreCase(
                result.commitSha()
        )) {

            throw new IllegalArgumentException(
                    "Invalid result commit SHA"
            );
        }

        if (!"done".equalsIgnoreCase(result.status())
                && !"completed".equalsIgnoreCase(
                result.status()
        )) {

            throw new IllegalArgumentException(
                    "Analysis is not completed"
            );
        }

        if (!driftAlertRepository.lockProjectAtBase(
                projectId, baseSha
        )) {

            throw new IllegalStateException(
                    "Project base commit has changed"
            );
        }

        var matched = result.documents()
                .stream()
                .filter(doc -> docId.equals(doc.docId()))
                .toList();

        if (matched.size() != 1) {
            throw new IllegalArgumentException(
                    "Expected exactly one document"
            );
        }

        var doc = matched.get(0);

        Long documentPk =
                ingestionRepository.findDocumentId(
                        projectId, docId
                );

        if (documentPk == null) {
            throw new IllegalArgumentException(
                    "Document does not exist"
            );
        }

        // Validate document mappings before writing.
        if (doc.sourceNodeIds() == null
                || doc.sourceNodeIds().isEmpty()) {

            throw new IllegalArgumentException(
                    "Missing source node mappings"
            );
        }

        var uniqueNodeIds =
                new HashSet<>(doc.sourceNodeIds());

        if (uniqueNodeIds.size()
                != doc.sourceNodeIds().size()) {

            throw new IllegalArgumentException(
                    "Duplicate source node IDs"
            );
        }

        for (String nodeId : uniqueNodeIds) {

            Integer count = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM code_map_node_snapshots
                    WHERE project_id = ?
                      AND commit_sha = ?
                      AND node_id = ?
                    """,
                    Integer.class,
                    projectId,
                    baseSha,
                    nodeId
            );

            if (count == null || count == 0) {
                throw new IllegalArgumentException(
                        "Unknown source node: " + nodeId
                );
            }
        }

        if (doc.markdown() == null
                || doc.markdown().isBlank()
                || doc.title() == null
                || doc.title().isBlank()) {

            throw new IllegalArgumentException(
                    "Invalid document content"
            );
        }

        String sourceNodeIdsJson =
                objectMapper.writeValueAsString(
                        doc.sourceNodeIds()
                );

        // Update only the selected document.
        ingestionRepository.upsertDocument(
                projectId,
                doc.docId(),
                doc.title(),
                doc.path(),
                doc.markdown(),
                doc.mermaidDiagram(),
                sourceNodeIdsJson
        );

        // Replace specs only for this document.
        ingestionRepository.deleteSpecsByDocumentId(
                documentPk
        );

        for (var spec : doc.specs()) {

            if (spec.key() == null
                    || spec.key().isBlank()) {

                throw new IllegalArgumentException(
                        "Invalid document spec"
                );
            }

            ingestionRepository.insertDocSpec(
                    documentPk,
                    spec.key(),
                    spec.value() != null
                            ? spec.value() : ""
            );
        }

        // Update document version after saving all specs.
        jdbcTemplate.update(
                """
                UPDATE documents
                SET source_commit_sha = ?
                WHERE project_id = ?
                  AND doc_id = ?
                """,
                headSha,
                projectId,
                docId
        );
    }
    @Transactional(rollbackFor = Exception.class)
    public int updateDocuments(
            long projectId,
            String baseSha,
            String headSha,
            JobResult result
    ) throws Exception {

        if (result == null
                || result.documents() == null
                || result.documents().isEmpty()) {
            throw new IllegalArgumentException(
                    "Missing updated documents"
            );
        }

        var seenDocIds = new HashSet<String>();
        int updatedCount = 0;

        for (var doc : result.documents()) {

            if (doc == null
                    || doc.docId() == null
                    || doc.docId().isBlank()) {
                throw new IllegalArgumentException(
                        "Invalid document ID"
                );
            }

            if (!seenDocIds.add(doc.docId())) {
                throw new IllegalArgumentException(
                        "Duplicate document: " + doc.docId()
                );
            }

            // Preserve the full-project overview.
            if ("doc_overview".equals(doc.docId())
                    || "overview.md".equals(doc.path())) {
                continue;
            }

            updateDocument(
                    projectId,
                    baseSha,
                    headSha,
                    doc.docId(),
                    result
            );

            updatedCount++;
        }

        if (updatedCount == 0) {
            throw new IllegalStateException(
                    "No function documents updated"
            );
        }

        return updatedCount;
    }
}
