package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuestionValidatorTest {

    @Test
    void detectsMissingDocAndNodeIdsAndSuggestsMappingFromSourceNodeIds() {
        List<DocumentDto> docs = List.of(
                new DocumentDto("doc_fn_login", "Login", "login.md", "", null,
                        List.of("node_login"), List.of(new SpecItem("Mục đích", "Đăng nhập"))),
                new DocumentDto("doc_overview", "Overview", "overview.md", "", null,
                        List.of("node_login", "node_reg"), List.of(new SpecItem("Mục đích", "Tổng quan")))
        );
        List<CodeMapNode> nodes = List.of(
                new CodeMapNode("node_login", "login", "auth.js", 1, 20, List.of()),
                new CodeMapNode("node_reg", "register", "auth.js", 21, 40, List.of())
        );

        List<SearchEvaluator.EvalQuestion> questions = List.of(
                new SearchEvaluator.EvalQuestion(
                        "q01", "single_file", "", "Login endpoint?",
                        List.of("doc-auth-01"), null, List.of("node_login", "node_gone"), List.of("endpoint")
                ),
                new SearchEvaluator.EvalQuestion(
                        "q02", "single_file", "", "Valid?",
                        List.of("doc_fn_login"), null, List.of("node_login"), List.of()
                ),
                new SearchEvaluator.EvalQuestion(
                        "t01", "trap", "", "Trap?",
                        List.of(), null, List.of(), List.of()
                )
        );

        QuestionValidator validator = new QuestionValidator();
        QuestionValidator.ValidationReport report = validator.validate(questions, docs, nodes);

        assertEquals(3, report.totalQuestions());
        assertEquals(2, report.evaluatedNonTrapQuestions());
        assertEquals(1, report.questionsWithIssues());
        assertEquals(1, report.missingDocRefCount());
        assertEquals(1, report.missingNodeRefCount());

        QuestionValidator.ValidationIssue issue = report.issues().get(0);
        assertEquals("q01", issue.questionId());
        assertEquals(List.of("doc-auth-01"), issue.missingDocIds());
        assertEquals(List.of("node_gone"), issue.missingNodeIds());
        assertEquals(List.of("doc_fn_login", "doc_overview"), issue.suggestedDocIdsByNode().get("node_login"));
        assertTrue(validator.renderMarkdown(report, "test", "sha1").contains("doc-auth-01"));
    }
}
