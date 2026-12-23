package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Kiểm tra tính hợp lệ của đáp án chuẩn trong bộ câu hỏi tìm kiếm đối chiếu với dữ liệu thật
 * ({@code documents} và {@code code_map}), KHÔNG tự sửa file câu hỏi.
 * Với dữ liệu {@code granularity = node}, gợi ý ánh xạ {@code expected_node_ids -> doc_id}
 * thông qua {@code source_node_ids}.
 */
public class QuestionValidator {

    public record ValidationIssue(
            String questionId,
            String questionType,
            String question,
            List<String> missingDocIds,
            List<String> missingNodeIds,
            Map<String, List<String>> suggestedDocIdsByNode
    ) {
        public boolean hasIssue() {
            return !missingDocIds.isEmpty() || !missingNodeIds.isEmpty();
        }
    }

    public record ValidationReport(
            int totalQuestions,
            int evaluatedNonTrapQuestions,
            int questionsWithIssues,
            int missingDocRefCount,
            int missingNodeRefCount,
            List<ValidationIssue> issues
    ) {
    }

    public ValidationReport validate(
            List<SearchEvaluator.EvalQuestion> questions,
            List<DocumentDto> documents,
            List<CodeMapNode> nodes) {
        Set<String> existingDocIds = documents.stream()
                .filter(d -> d != null && d.docId() != null)
                .map(DocumentDto::docId)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        Set<String> existingNodeIds = nodes.stream()
                .filter(n -> n != null && n.nodeId() != null)
                .map(CodeMapNode::nodeId)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        Map<String, List<String>> docIdsByNodeId = new LinkedHashMap<>();
        for (DocumentDto doc : documents) {
            if (doc == null || doc.docId() == null || doc.sourceNodeIds() == null) {
                continue;
            }
            for (String nodeId : doc.sourceNodeIds()) {
                if (nodeId != null && !nodeId.isBlank()) {
                    docIdsByNodeId.computeIfAbsent(nodeId, k -> new ArrayList<>()).add(doc.docId());
                }
            }
        }

        int nonTrap = 0;
        int missingDocRefCount = 0;
        int missingNodeRefCount = 0;
        List<ValidationIssue> issues = new ArrayList<>();

        for (SearchEvaluator.EvalQuestion q : questions) {
            if (q == null || q.isTrap()) {
                continue;
            }
            nonTrap++;

            List<String> missingDocs = new ArrayList<>();
            for (String docId : q.effectiveExpectedDocIds()) {
                if (!existingDocIds.contains(docId)) {
                    missingDocs.add(docId);
                    missingDocRefCount++;
                }
            }

            List<String> missingNodes = new ArrayList<>();
            Map<String, List<String>> suggestions = new LinkedHashMap<>();
            if (q.expectedNodeIds() != null) {
                for (String nodeId : q.expectedNodeIds()) {
                    if (nodeId == null || nodeId.isBlank()) {
                        continue;
                    }
                    if (!existingNodeIds.contains(nodeId)) {
                        missingNodes.add(nodeId);
                        missingNodeRefCount++;
                    }
                    List<String> mapped = docIdsByNodeId.get(nodeId);
                    if (mapped != null && !mapped.isEmpty()) {
                        suggestions.put(nodeId, List.copyOf(mapped));
                    }
                }
            }

            if (!missingDocs.isEmpty() || !missingNodes.isEmpty()) {
                issues.add(new ValidationIssue(
                        q.id(),
                        q.type(),
                        q.question(),
                        List.copyOf(missingDocs),
                        List.copyOf(missingNodes),
                        suggestions
                ));
            }
        }

        return new ValidationReport(
                questions.size(),
                nonTrap,
                issues.size(),
                missingDocRefCount,
                missingNodeRefCount,
                List.copyOf(issues)
        );
    }

    public String renderMarkdown(ValidationReport report, String sourceLabel, String commitSha) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Kiểm tra tính hợp lệ của đáp án chuẩn (`question_validation`)\n\n");
        sb.append("- **Nguồn dữ liệu:** ").append(sourceLabel).append("\n");
        sb.append("- **Commit SHA:** `").append(commitSha).append("`\n");
        sb.append("- **Tổng câu hỏi:** ").append(report.totalQuestions()).append(" (")
                .append(report.evaluatedNonTrapQuestions()).append(" câu không phải trap)\n");
        sb.append("- **Số câu có đáp án không còn khớp dữ liệu thật:** **")
                .append(report.questionsWithIssues()).append("/").append(report.evaluatedNonTrapQuestions())
                .append("**\n");
        sb.append("- **Số lượt `expected_doc_ids` không tồn tại:** ").append(report.missingDocRefCount()).append("\n");
        sb.append("- **Số lượt `expected_node_ids` không tồn tại trong `code_map`:** ")
                .append(report.missingNodeRefCount()).append("\n\n");
        sb.append("> **Lưu ý:** Báo cáo này CHỈ liệt kê và gợi ý ánh xạ cho Vân duyệt, **KHÔNG** tự động sửa `eval/questions.json`.\n\n");

        if (report.issues().isEmpty()) {
            sb.append("_Tất cả đáp án chuẩn đều khớp với dữ liệu hiện tại._\n");
            return sb.toString();
        }

        sb.append("## Danh sách câu cần rà soát\n\n");
        sb.append("| Câu | Loại | Câu hỏi | `expected_doc_ids` thiếu | `expected_node_ids` thiếu | Gợi ý ánh xạ `node -> doc_id` |\n");
        sb.append("| --- | --- | --- | --- | --- | --- |\n");
        for (ValidationIssue issue : report.issues()) {
            String missingDocs = issue.missingDocIds().isEmpty() ? "-" : String.join(", ", issue.missingDocIds());
            String missingNodes = issue.missingNodeIds().isEmpty() ? "-" : String.join(", ", issue.missingNodeIds());
            String suggestion = issue.suggestedDocIdsByNode().isEmpty()
                    ? "_(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_"
                    : issue.suggestedDocIdsByNode().entrySet().stream()
                    .map(e -> "`" + e.getKey() + "` -> " + String.join(", ", e.getValue()))
                    .collect(Collectors.joining("; "));
            sb.append("| `").append(issue.questionId()).append("` | `")
                    .append(issue.questionType() != null ? issue.questionType() : "")
                    .append("` | ").append(escapePipe(issue.question()))
                    .append(" | ").append(escapePipe(missingDocs))
                    .append(" | ").append(escapePipe(missingNodes))
                    .append(" | ").append(escapePipe(suggestion)).append(" |\n");
        }
        return sb.toString();
    }

    private String escapePipe(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
    }
}
