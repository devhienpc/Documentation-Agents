
package com.example.docsportal.drift;

import com.example.docsportal.dto.JobResult;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL:jdbc:mysql://localhost:3306/docs_portal?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC}",
        "spring.datasource.username=${DB_USERNAME:docs_user}",
        "spring.datasource.password=${DB_PASSWORD:docs_password_example}",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none",
        "group21.base-url=http://localhost:3000",
        "group21.api-key=mock-api-key-example"
})
class DriftUpdateServiceIntegrationTest {

    @Autowired
    private DriftUpdateService service;

    private static final String HEAD_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String DOC_ID =
            "doc_module_feature_auth";

    private static final List<String> CHANGED_FILES =
            List.of("server/routes/auth.js");

    private JobResult request(String docId)
            throws Exception {

        return service.requestUpdatedDocuments(
                "NhuPhuc205",
                "TodoAppCloud",
                "eval-v2/D01-token-expiry",
                HEAD_SHA,
                CHANGED_FILES,
                docId
        );
    }

    @Test
    void shouldRequestUpdatedDocument() throws Exception {

        JobResult result = request(DOC_ID);

        assertNotNull(result);
        assertEquals(HEAD_SHA, result.commitSha());
        assertEquals("done", result.status());
        assertEquals(1, result.documents().size());

        var doc = result.documents().get(0);

        assertEquals(DOC_ID, doc.docId());
        assertTrue(doc.markdown().contains("1d"));
        assertFalse(doc.markdown().contains("7d"));
        assertEquals(5, doc.specs().size());
        assertEquals(6, doc.sourceNodeIds().size());
    }

    @Test
    void shouldReturnCorrectNodeIds() throws Exception {

        JobResult result = request(DOC_ID);

        List<String> nodeIds = result.codeMap()
                .stream()
                .map(node -> node.nodeId())
                .toList();

        assertEquals(4, nodeIds.size());

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_sign_token"
        ));

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_ensure_database_ready"
        ));

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_post_register"
        ));

        assertTrue(nodeIds.contains(
                "fn_server_routes_auth_post_login"
        ));
    }

    @Test
    void shouldRejectMissingDocument() {

        assertThrows(
                IllegalStateException.class,
                () -> request("doc_not_found")
        );
    }

    @Test
    void shouldRejectInvalidCommitSha() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.requestUpdatedDocuments(
                        "NhuPhuc205",
                        "TodoAppCloud",
                        "eval-v2/D01-token-expiry",
                        "invalid-sha",
                        CHANGED_FILES,
                        DOC_ID
                )
        );
    }

    @Test
    void shouldRejectEmptyChangedFiles() {

        assertThrows(
                IllegalArgumentException.class,
                () -> service.requestUpdatedDocuments(
                        "NhuPhuc205",
                        "TodoAppCloud",
                        "eval-v2/D01-token-expiry",
                        HEAD_SHA,
                        List.of(),
                        DOC_ID
                )
        );
    }
}
