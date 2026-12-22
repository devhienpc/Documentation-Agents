package com.example.docsportal.eval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class DriftDatasetTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private List<DriftCase> load(String filename) throws Exception {
        Path path = Path.of("..", "eval", filename);

        if (!Files.exists(path)) {
            path = Path.of("eval", filename);
        }

        return mapper.readValue(
                path.toFile(),
                new TypeReference<List<DriftCase>>() {}
        );
    }

    @Test
    void devDatasetHasFiveCases() throws Exception {
        assertEquals(5, load("drift_cases_dev.json").size());
    }

    @Test
    void testDatasetHasFiveCases() throws Exception {
        assertEquals(5, load("drift_cases_test.json").size());
    }

    @Test
    void datasetsDoNotOverlap() throws Exception {
        Set<String> devIds = load("drift_cases_dev.json")
                .stream()
                .map(DriftCase::caseId)
                .collect(Collectors.toSet());

        Set<String> testIds = load("drift_cases_test.json")
                .stream()
                .map(DriftCase::caseId)
                .collect(Collectors.toSet());

        assertTrue(
                java.util.Collections.disjoint(devIds, testIds)
        );
    }

    @Test
    void datasetsHaveBalancedLabels() throws Exception {
        for (String file : List.of(
                "drift_cases_dev.json",
                "drift_cases_test.json")) {

            List<DriftCase> cases = load(file);

            assertEquals(2, cases.stream()
                    .filter(c -> "major_drift".equals(c.label()))
                    .count());

            assertEquals(2, cases.stream()
                    .filter(c -> "minor".equals(c.label()))
                    .count());

            assertEquals(1, cases.stream()
                    .filter(c -> "no_change".equals(c.label()))
                    .count());
        }
    }

    @Test
    void labeledBySupportsArray() throws Exception {
        DriftCase dc = mapper.readValue(
                "{\"labeled_by\":[\"Phuc\",\"Hien\"]}",
                DriftCase.class
        );

        assertEquals("Phuc, Hien", dc.labeledBy());
    }

    @Test
    void labeledBySupportsString() throws Exception {
        DriftCase dc = mapper.readValue(
                "{\"labeled_by\":\"Phuc\"}",
                DriftCase.class
        );

        assertEquals("Phuc", dc.labeledBy());
    }
}