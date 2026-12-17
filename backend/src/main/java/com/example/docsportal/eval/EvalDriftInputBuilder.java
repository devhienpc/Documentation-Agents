package com.example.docsportal.eval;

import com.example.docsportal.drift.ChangedNode;
import com.example.docsportal.drift.DocContext;
import com.example.docsportal.drift.DriftInput;
import com.example.docsportal.drift.FileDiff;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;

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

        // Bản tạm: coi mọi node thuộc file bị đổi là bị ảnh hưởng
        List<ChangedNode> affectedNodes = new ArrayList<>();
        Set<String> affectedNodeIds = new LinkedHashSet<>();
        if (allNodes != null) {
            for (CodeMapNode node : allNodes) {
                if (node == null || node.filePath() == null) {
                    continue;
                }
                if (changedPaths.contains(normalizePath(node.filePath()))) {
                    affectedNodeIds.add(node.nodeId());
                    affectedNodes.add(new ChangedNode(
                            node.nodeId(),
                            node.name(),
                            node.filePath(),
                            node.startLine() != null ? node.startLine() : 0,
                            node.endLine() != null ? node.endLine() : 0
                    ));
                }
            }
        }

        List<DocContext> relatedDocs = new ArrayList<>();
        if (allDocuments != null && !affectedNodeIds.isEmpty()) {
            for (DocumentDto doc : allDocuments) {
                if (doc == null || doc.sourceNodeIds() == null) {
                    continue;
                }
                boolean matches = doc.sourceNodeIds().stream().anyMatch(affectedNodeIds::contains);
                if (matches) {
                    relatedDocs.add(new DocContext(
                            doc.docId(),
                            doc.title(),
                            doc.path(),
                            doc.specs(),
                            doc.sourceNodeIds()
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
        return p.toLowerCase(Locale.ROOT);
    }
}
