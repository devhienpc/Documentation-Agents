package com.example.docsportal.eval;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DriftEvalRunnerTest {

    @Test
    void selectsDevDataset() {
        assertEquals(
                "eval/drift_cases_dev.json",
                DriftEvalRunner.resolveDatasetPath("dev")
        );
    }

    @Test
    void selectsTestDataset() {
        assertEquals(
                "eval/drift_cases_test.json",
                DriftEvalRunner.resolveDatasetPath("test")
        );
    }

    @Test
    void selectsAllDataset() {
        assertEquals(
                "eval/drift_cases.json",
                DriftEvalRunner.resolveDatasetPath("all")
        );
    }

    @Test
    void rejectsInvalidSplit() {
        assertThrows(
                IllegalArgumentException.class,
                () -> DriftEvalRunner.resolveDatasetPath("invalid")
        );
    }
}