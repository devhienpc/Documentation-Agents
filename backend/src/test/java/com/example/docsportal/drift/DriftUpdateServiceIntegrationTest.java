package com.example.docsportal.drift;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.example.docsportal.drift.DriftRealFixture.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL:jdbc:mysql://localhost:3306/docs_portal_main?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC}",
        "spring.datasource.username=${DB_USERNAME:docs_user}",
        "spring.datasource.password=${DB_PASSWORD:docs_password_example}",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none"
})
class DriftUpdateServiceIntegrationTest {

    @Autowired
    private DriftUpdateService service;

    @MockBean
    private Group21Client group21Client;

    private JobResult result;

    @BeforeEach
    void setup() throws Exception {

        result = MAPPER.treeToValue(
                readRaw("raw_result_D01.json"),
                JobResult.class
        );

        var jobJson = MAPPER.createObjectNode();

        jobJson.put("job_id", result.jobId());
        jobJson.put("status", "processing");

        var started = MAPPER.treeToValue(
                jobJson, AnalyzeJobResponse.class
        );

        when(group21Client.startAnalyze(
                any(AnalyzeRequest.class)
        )).thenReturn(started);

        when(group21Client.pollUntilDone(
                result.jobId()
        )).thenReturn(result);
    }

    private JobResult request(String docId)
            throws Exception {

        return service.requestUpdatedDocuments(
                OWNER,
                REPO,
                BRANCH,
                HEAD,
                List.of(AUTH_FILE),
                docId
        );
    }

    @Test
    void shouldRequestUpdatedDocument() throws Exception {

        var data = request(DOC_ID);

        assertNotNull(data);
        assertEquals(HEAD, data.commitSha());
        assertEquals("done", data.status());

        assertEquals(5, data.documents().size());

        var doc = data.documents().stream()
                .filter(d -> DOC_ID.equals(d.docId()))
                .findFirst()
                .orElseThrow();

        assertTrue(doc.markdown().contains("1d"));
        assertFalse(doc.markdown().contains("7d"));

        assertEquals(
                List.of(NODE_ID),
                doc.sourceNodeIds()
        );

        assertFalse(doc.specs().isEmpty());

        verify(group21Client).pollUntilDone(result.jobId());
    }

    @Test
    void shouldReturnCorrectNodeIds() throws Exception {

        var nodeIds = request(DOC_ID).codeMap()
                .stream()
                .map(n -> n.nodeId())
                .toList();

        assertEquals(4, nodeIds.size());

        assertTrue(nodeIds.contains(NODE_ID));

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_ensure_database_ready"
        ));

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_post_api_auth_register"
        ));

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_post_api_auth_login"
        ));
    }

    @Test
    void shouldRejectMissingDocument() {

        assertThrows(IllegalStateException.class, () ->
                request("doc_not_found")
        );
    }

    @Test
    void shouldRejectInvalidCommitSha() {

        assertThrows(IllegalArgumentException.class, () ->
                service.requestUpdatedDocuments(
                        OWNER,
                        REPO,
                        BRANCH,
                        "invalid-sha",
                        List.of(AUTH_FILE),
                        DOC_ID
                )
        );
    }

    @Test
    void shouldRejectEmptyChangedFiles() {

        assertThrows(IllegalArgumentException.class, () ->
                service.requestUpdatedDocuments(
                        OWNER,
                        REPO,
                        BRANCH,
                        HEAD,
                        List.of(),
                        DOC_ID
                )
        );
    }
}