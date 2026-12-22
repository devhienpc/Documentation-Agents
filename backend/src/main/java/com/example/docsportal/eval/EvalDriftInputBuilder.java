package com.example.docsportal.eval;

import com.example.docsportal.drift.ChangedNode;
import com.example.docsportal.drift.DocContext;
import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.FileDiff;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.code.GitDiffParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ dựng {@link DriftInput} độc lập phục vụ chạy đo Doc-Drift.
 * <p>
 * TODO: Thay bản tạm (lấy toàn bộ node thuộc file bị đổi) bằng bộ đối chiếu diff thật ({@code DiffMapper})
 * của Phúc khi interface đối chiếu diff được tích hợp.
 */
public class EvalDriftInputBuilder {

    private static final Pattern DIFF_GIT_HEADER = Pattern.compile("^diff --git a/(.+?) b/(.+)$");

    /**
     * Dựng {@link DriftInput} từ {@link DriftCase}, nội dung patch và dữ liệu {@code code_map}/{@code documents}.
     */
    public DriftInput build(
            String projectId,
            DriftCase driftCase,
            String rawPatch,
            List<CodeMapNode> allNodes,
            List<DocumentDto> allDocuments
    ) {
        List<FileDiff> diffs = parseUnifiedPatchByFile(rawPatch, driftCase.changedFiles());

        Set<String> changedPaths = new LinkedHashSet<>();
        for (String path : driftCase.changedFiles()) {
            if (path != null && !path.isBlank()) {
                changedPaths.add(normalizePath(path));
            }
        }
        for (FileDiff diff : diffs) {
            if (diff.filePath() != null && !diff.filePath().isBlank()) {
                changedPaths.add(normalizePath(diff.filePath()));
            }
        }

        var parsedDiffs = GitDiffParser.parseUnifiedDiff(rawPatch);

        Map<String, GitDiffParser.FileDiff> diffsByPath =
                new LinkedHashMap<>();

        for (var fileDiff : parsedDiffs.values()) {
            if (fileDiff.oldPath() != null) {
                diffsByPath.put(
                        normalizePath(fileDiff.oldPath()),
                        fileDiff
                );
            }
        }

        List<ChangedNode> affectedNodes = new ArrayList<>();
        Set<String> affectedNodeIds = new LinkedHashSet<>();

        if (allNodes != null) {

            for (CodeMapNode node : allNodes) {

                if (node == null
                        || node.nodeId() == null
                        || node.filePath() == null
                        || node.startLine() == null
                        || node.endLine() == null) {
                    continue;
                }

                var fileDiff = diffsByPath.get(
                        normalizePath(node.filePath())
                );

                if (fileDiff == null || fileDiff.added()) {
                    continue;
                }

                boolean affected =
                        fileDiff.deleted()
                                || fileDiff.renamed()
                                || fileDiff.oldLineRanges()
                                .stream()
                                .anyMatch(range -> range.overlaps(
                                        node.startLine(),
                                        node.endLine()
                                ));

                if (!affected) {
                    continue;
                }

                if (affectedNodeIds.add(node.nodeId())) {

                    affectedNodes.add(new ChangedNode(
                            node.nodeId(),
                            node.name(),
                            node.filePath(),
                            node.startLine(),
                            node.endLine()
                    ));
                }
            }
        }

        // Collect nodes belonging to changed files.
        Set<String> fileNodeIds = new LinkedHashSet<>();

        if (allNodes != null) {
            for (CodeMapNode node : allNodes) {

                if (node == null
                        || node.nodeId() == null
                        || node.filePath() == null) {
                    continue;
                }

                if (changedPaths.contains(
                        normalizePath(node.filePath()))) {

                    fileNodeIds.add(node.nodeId());
                }
            }
        }

// Check for changes outside existing nodes.
        boolean outsideNodeChange =
                affectedNodeIds.isEmpty()
                        && !fileNodeIds.isEmpty();

        boolean structuralChange = parsedDiffs.values()
                .stream()
                .anyMatch(file ->
                        file.deleted() || file.renamed()
                ) && !fileNodeIds.isEmpty();

        List<DocContext> relatedDocs = new ArrayList<>();

        Set<String> selectedDocIds = new LinkedHashSet<>();

        if (allDocuments != null) {

            for (DocumentDto doc : allDocuments) {

                if (doc == null || doc.docId() == null) {
                    continue;
                }

                List<String> sourceIds =
                        doc.sourceNodeIds() != null
                                ? doc.sourceNodeIds()
                                : List.of();

                boolean overview =
                        "doc_overview".equals(doc.docId())
                                || "overview.md".equals(doc.path());

                boolean directMatch = sourceIds.stream()
                        .anyMatch(affectedNodeIds::contains);

                boolean fileMatch = sourceIds.stream()
                        .anyMatch(fileNodeIds::contains);

                boolean include;

                if (overview) {

                    include = directMatch
                            || outsideNodeChange
                            || structuralChange;

                } else {

                    include = directMatch
                            || (outsideNodeChange && fileMatch);
                }

                if (include && selectedDocIds.add(doc.docId())) {

                    relatedDocs.add(new DocContext(
                            doc.docId(),
                            doc.title(),
                            doc.path(),
                            doc.specs(),
                            sourceIds
                    ));
                }
            }
        }

        return new DriftInput(
                projectId != null ? projectId : "eval-project",
                driftCase.baseSha(),
                driftCase.caseSha(),
                diffs,
                affectedNodes,
                relatedDocs
        );
    }

    static List<FileDiff> parseUnifiedPatchByFile(String rawPatch, List<String> fallbackFiles) {
        if (rawPatch == null || rawPatch.isBlank()) {
            return List.of();
        }
        String[] lines = rawPatch.split("\\r?\\n", -1);
        Map<String, StringBuilder> perFile = new LinkedHashMap<>();
        String currentFile = null;

        for (String line : lines) {
            Matcher m = DIFF_GIT_HEADER.matcher(line);
            if (m.matches()) {
                currentFile = normalizePath(m.group(2));
                perFile.computeIfAbsent(currentFile, ignored -> new StringBuilder()).append(line).append("\n");
            } else if (currentFile != null) {
                perFile.get(currentFile).append(line).append("\n");
            }
        }

        if (perFile.isEmpty()) {
            String fallbackPath = (fallbackFiles != null && !fallbackFiles.isEmpty()) ? fallbackFiles.get(0) : "unknown";
            return List.of(new FileDiff(fallbackPath, rawPatch, false));
        }

        List<FileDiff> result = new ArrayList<>(perFile.size());
        for (Map.Entry<String, StringBuilder> entry : perFile.entrySet()) {
            result.add(new FileDiff(entry.getKey(), entry.getValue().toString(), false));
        }
        return result;
    }

    static String normalizePath(String path) {
        if (path == null) {
            return "";
        }
        String p = path.trim().replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        if (p.startsWith("a/") || p.startsWith("b/")) {
            p = p.substring(2);
        }
        return p;
    }
}
