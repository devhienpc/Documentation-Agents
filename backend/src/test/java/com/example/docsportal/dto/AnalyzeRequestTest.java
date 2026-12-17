
package com.example.docsportal.dto;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AnalyzeRequestTest {

    private final ObjectMapper objectMapper =
            new ObjectMapper();

    private static final String REPO_URL =
            "https://github.com/NhuPhuc205/TodoAppCloud";

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String CASE_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    @Test
    void fullAnalysis_shouldKeepOldRequestFormat()
            throws Exception {

        AnalyzeRequest request = new AnalyzeRequest(
                REPO_URL,
                "master",
                BASE_SHA
        );

        var json = objectMapper.readTree(
                objectMapper.writeValueAsString(request)
        );

        assertEquals(REPO_URL, json.get("repo_url").asText());
        assertEquals("master", json.get("branch").asText());
        assertEquals(BASE_SHA, json.get("commit_sha").asText());

        assertFalse(json.has("changed_files"));
    }

    @Test
    void incrementalAnalysis_shouldIncludeChangedFiles()
            throws Exception {

        AnalyzeRequest request = new AnalyzeRequest(
                REPO_URL,
                "eval-v2/D01-token-expiry",
                CASE_SHA,
                List.of("server/routes/auth.js")
        );

        var json = objectMapper.readTree(
                objectMapper.writeValueAsString(request)
        );

        assertEquals(CASE_SHA, json.get("commit_sha").asText());

        assertTrue(json.has("changed_files"));

        assertEquals(
                "server/routes/auth.js",
                json.get("changed_files").get(0).asText()
        );
    }

    @Test
    void incrementalAnalysis_shouldSupportMultipleFiles()
            throws Exception {

        AnalyzeRequest request = new AnalyzeRequest(
                REPO_URL,
                "master",
                CASE_SHA,
                List.of(
                        "server/routes/auth.js",
                        "server/middleware/auth.js"
                )
        );

        var json = objectMapper.readTree(
                objectMapper.writeValueAsString(request)
        );

        assertEquals(
                2,
                json.get("changed_files").size()
        );
    }

    @Test
    void changedFiles_shouldBeImmutable() {

        var files = new java.util.ArrayList<String>();

        files.add("server/routes/auth.js");

        AnalyzeRequest request = new AnalyzeRequest(
                REPO_URL,
                "master",
                CASE_SHA,
                files
        );

        files.clear();

        assertEquals(
                1,
                request.changedFiles().size()
        );
    }
}
