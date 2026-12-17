
package com.example.docsportal.drift;

import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.GitDiffParser;
import com.example.docsportal.dto.SpecItem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
public class DriftInputAdapter {

    private final DriftCandidateService candidateService;
    private final JdbcTemplate jdbcTemplate;

    public DriftInputAdapter(
            DriftCandidateService candidateService,
            JdbcTemplate jdbcTemplate
    ) {
        this.candidateService = candidateService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public DriftInput build(
            DriftAnalysisService.DriftResult analysis
    ) {
        var context = candidateService.prepareContext(analysis);

        List<ChangedNode> nodes = analysis.affectedNodes()
                .stream()
                .map(node -> new ChangedNode(
                        node.nodeId(),
                        node.name(),
                        node.filePath(),
                        node.startLine(),
                        node.endLine()
                ))
                .toList();

        List<DocContext> documents = context.documents()
                .stream()
                .map(doc -> new DocContext(
                        doc.docId(),
                        doc.title(),
                        doc.path(),
                        doc.specs().stream()
                                .map(spec -> new SpecItem(
                                        spec.key(),
                                        spec.value()
                                ))
                                .toList(),
                        loadSourceNodeIds(
                                context.projectId(),
                                context.baseSha(),
                                doc.docId()
                        )
                ))
                .toList();

        return new DriftInput(
                String.valueOf(context.projectId()),
                context.baseSha(),
                context.caseSha(),
                splitDiff(context.diff()),
                nodes,
                documents
        );
    }

    private List<String> loadSourceNodeIds(
            long projectId,
            String commitSha,
            String docId
    ) {
        return jdbcTemplate.query(
                """
                SELECT node_id
                FROM doc_source_nodes
                WHERE project_id = ?
                  AND commit_sha = ?
                  AND doc_id = ?
                ORDER BY node_id
                """,
                (rs, rowNum) -> rs.getString("node_id"),
                projectId,
                commitSha,
                docId
        );
    }

    private List<FileDiff> splitDiff(String rawDiff) {

        if (rawDiff == null || rawDiff.isBlank()) {
            return List.of();
        }

        List<FileDiff> result = new ArrayList<>();

        String[] patches = rawDiff.split(
                "(?m)(?=^diff --git )"
        );

        for (String patch : patches) {

            if (patch.isBlank()) {
                continue;
            }

            var parsed = GitDiffParser.parseUnifiedDiff(patch);

            if (parsed.size() != 1) {
                throw new IllegalStateException(
                        "Cannot identify changed file from diff"
                );
            }

            var file = parsed.values().iterator().next();

            String filePath = file.newPath() != null
                    ? file.newPath()
                    : file.oldPath();

            result.add(new FileDiff(
                    filePath,
                    patch,
                    false
            ));
        }

        return List.copyOf(result);
    }
}
