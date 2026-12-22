package com.example.docsportal.eval;

import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class EvalDriftInputBuilderTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private Path resolvePath(String path) {
        Path direct = Path.of(path);
        return Files.isRegularFile(direct)
                ? direct : Path.of("..").resolve(path);
    }

    @Test
    void testAllTenCases() throws Exception {

        List<DriftCase> cases = mapper.readValue(
                resolvePath("eval/drift_cases.json").toFile(),
                new TypeReference<List<DriftCase>>() {}
        );

        JobResult snapshot = mapper.readValue(
                resolvePath("mock-2.1/result_1.json").toFile(),
                JobResult.class
        );

        assertEquals(10, cases.size());

        var builder = new EvalDriftInputBuilder();

        for (DriftCase dc : cases) {

            assertEquals(dc.baseSha(), snapshot.commitSha());

            String patch = Files.readString(
                    resolvePath("eval/patches/"
                            + dc.caseId() + ".patch")
            );

            var input = builder.build(
                    "test-project",
                    dc,
                    patch,
                    snapshot.codeMap(),
                    snapshot.documents()
            );

            Set<String> nodes = input.affectedNodes()
                    .stream()
                    .map(node -> node.nodeId())
                    .collect(Collectors.toSet());

            Set<String> docs = input.relatedDocs()
                    .stream()
                    .map(doc -> doc.docId())
                    .collect(Collectors.toSet());

            System.out.println("========================");
            System.out.println("CASE: " + dc.caseId());
            System.out.println("LABEL: " + dc.label());
            System.out.println("NODES: " + nodes);
            System.out.println("DOCS: " + docs);

            switch (dc.caseId()) {

                case "D01", "D07", "D08" -> {
                    assertEquals(
                            Set.of("fn_server_routes_auth_sign_token"),
                            nodes
                    );

                    assertTrue(docs.contains(
                            "doc_fn_server_routes_auth_sign_token"
                    ));

                    assertFalse(docs.contains(
                            "doc_fn_server_routes_auth_post_api_auth_login"
                    ));
                }

                case "D02", "D03", "D05" -> {
                    assertEquals(
                            Set.of(
                                    "fn_server_routes_auth_post_api_auth_register"
                            ),
                            nodes
                    );

                    assertTrue(docs.contains(
                            "doc_fn_server_routes_auth_post_api_auth_register"
                    ));
                }

                case "D04", "D06" -> {
                    assertTrue(nodes.isEmpty());
                    assertTrue(docs.contains("doc_overview"));
                }

                case "D09", "D10" -> {
                    assertTrue(nodes.isEmpty());
                    assertTrue(docs.isEmpty());
                }

                default -> fail("Unknown case: " + dc.caseId());
            }

            System.out.println("PASS: " + dc.caseId());
        }
    }
}
