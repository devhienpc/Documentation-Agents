
package com.example.docsportal.drift;

import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.example.docsportal.code.GitDiffParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class DriftCandidateService {

    private final JdbcTemplate jdbcTemplate;

    public DriftCandidateService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record DocumentSpec(
            String key,
            String value
    ) {}

    public record CandidateDocument(
            long id,
            String docId,
            String title,
            String path,
            List<DocumentSpec> specs
    ) {}

    public record CandidateContext(
            long projectId,
            String baseSha,
            String caseSha,
            String diff,
            List<String> changedFiles,
            List<String> affectedDocIds,
            List<String> candidateDocIds,
            List<CandidateDocument> documents
    ) {}

    @Transactional(readOnly = true)
    public CandidateContext prepareContext(DriftResult result) {

        validateCurrentBase(
                result.projectId(),
                result.baseCommitSha()
        );

        Set<String> candidateIds = new LinkedHashSet<>(
                result.affectedDocIds()
        );

        Set<String> fileDocIds = new LinkedHashSet<>();

        for (String filePath : result.changedFiles()) {

            List<String> relatedDocs = findDocsByFile(
                    result.projectId(),
                    result.baseCommitSha(),
                    filePath
            );

            fileDocIds.addAll(relatedDocs);
        }

        boolean outsideNodeChange =
                result.affectedNodes().isEmpty()
                        && !fileDocIds.isEmpty();

        boolean structuralChange =
                GitDiffParser.parseUnifiedDiff(result.diff())
                        .values()
                        .stream()
                        .anyMatch(file ->
                                file.deleted() || file.renamed()
                        ) && !fileDocIds.isEmpty();

        if (outsideNodeChange) {
            candidateIds.addAll(fileDocIds);
        }

        if (outsideNodeChange || structuralChange) {

            candidateIds.addAll(
                    findOverviewDocIds(result.projectId())
            );
        }

        List<CandidateDocument> documents = new ArrayList<>();

        for (String docId : candidateIds) {
            documents.add(
                    loadDocument(result.projectId(), docId)
            );
        }

        return new CandidateContext(
                result.projectId(),
                result.baseCommitSha(),
                result.headCommitSha(),
                result.diff(),
                result.changedFiles(),
                result.affectedDocIds(),
                List.copyOf(candidateIds),
                List.copyOf(documents)
        );
    }

    private void validateCurrentBase(
            long projectId,
            String baseSha
    ) {
        List<String> commits = jdbcTemplate.query(
                """
                SELECT latest_commit_sha
                FROM projects
                WHERE id = ?
                """,
                (rs, rowNum) ->
                        rs.getString("latest_commit_sha"),
                projectId
        );

        if (commits.isEmpty()
                || !baseSha.equalsIgnoreCase(commits.get(0))) {
            throw new IllegalStateException(
                    "Tài liệu hiện tại không thuộc base commit: "
                            + baseSha
            );
        }
    }

    private List<String> findDocsByFile(
            long projectId,
            String commitSha,
            String filePath
    ) {

        String sql = """
                SELECT DISTINCT s.doc_id
                FROM code_map_node_snapshots n
                JOIN doc_source_nodes s
                    ON s.project_id = n.project_id
                    AND s.commit_sha = n.commit_sha
                    AND s.node_id = n.node_id
                WHERE n.project_id = ?
                    AND n.commit_sha = ?
                    AND n.file_path = ?
                ORDER BY s.doc_id
                """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("doc_id"),
                projectId,
                commitSha,
                filePath.replace('\\', '/')
        );
    }

    private List<String> findOverviewDocIds(long projectId) {

        String sql = """
            SELECT DISTINCT doc_id
            FROM documents
            WHERE project_id = ?
              AND (
                  doc_id = 'doc_overview'
                  OR path = 'overview.md'
              )
            ORDER BY doc_id
            """;

        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getString("doc_id"),
                projectId
        );
    }

    private CandidateDocument loadDocument(
            long projectId,
            String docId
    ) {

        List<CandidateDocument> rows = jdbcTemplate.query(
                """
                SELECT id, doc_id, title, path
                FROM documents
                WHERE project_id = ?
                    AND doc_id = ?
                """,
                (rs, rowNum) -> new CandidateDocument(
                        rs.getLong("id"),
                        rs.getString("doc_id"),
                        rs.getString("title"),
                        rs.getString("path"),
                        List.of()
                ),
                projectId,
                docId
        );

        if (rows.isEmpty()) {
            throw new IllegalStateException(
                    "Không tìm thấy tài liệu: " + docId
            );
        }

        CandidateDocument doc = rows.get(0);

        List<DocumentSpec> specs = jdbcTemplate.query(
                """
                SELECT spec_key, spec_value
                FROM doc_specs
                WHERE document_id = ?
                ORDER BY id
                """,
                (rs, rowNum) -> new DocumentSpec(
                        rs.getString("spec_key"),
                        rs.getString("spec_value")
                ),
                doc.id()
        );

        return new CandidateDocument(
                doc.id(),
                doc.docId(),
                doc.title(),
                doc.path(),
                specs
        );
    }
}
