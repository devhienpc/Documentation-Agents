
package com.example.docsportal.drift;

import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${DB_URL:jdbc:mysql://localhost:3306/docs_portal?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC}",
        "spring.datasource.username=${DB_USERNAME:docs_user}",
        "spring.datasource.password=${DB_PASSWORD:docs_password_example}",
        "spring.datasource.driver-class-name=com.mysql.cj.jdbc.Driver",
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=none"
})
@Transactional
class DriftCandidateIntegrationTest {

    @Autowired
    private DriftCandidateService candidateService;

    private static final long PROJECT_ID = 1L;

    private static final String BASE_SHA =
            "58629bb3d8713716511c1c59263c3f8c86816474";

    private static final String D01_SHA =
            "c37b80797cee775d7b9e490816d10a6cc34663b2";

    private static final String D04_SHA =
            "0b95b08c2196d7d12e46ae43387183a9b9adcfb3";

    private static final String DOC_ID =
            "doc_module_feature_auth";

    private static final String AUTH_FILE =
            "server/routes/auth.js";

    private DriftResult createResult(
            String baseSha,
            String caseSha,
            List<String> affectedDocIds,
            List<String> changedFiles,
            String diff
    ) {
        return new DriftResult(
                PROJECT_ID,
                baseSha,
                caseSha,
                List.of(),
                affectedDocIds,
                changedFiles,
                diff
        );
    }

    @Test
    void directMapping_shouldKeepAffectedDocument() {

        var result = createResult(
                BASE_SHA,
                D01_SHA,
                List.of(DOC_ID),
                List.of(AUTH_FILE),
                "Token expiry changed"
        );

        var context = candidateService.prepareContext(result);

        assertTrue(
                context.candidateDocIds().contains(DOC_ID)
        );

        assertEquals(
                List.of(DOC_ID),
                context.affectedDocIds()
        );
    }

    @Test
    void newRoute_shouldFindCandidateByFile() {

        var result = createResult(
                BASE_SHA,
                D04_SHA,
                List.of(),
                List.of(AUTH_FILE),
                "Added GET /api/auth/status"
        );

        var context = candidateService.prepareContext(result);

        assertTrue(context.affectedDocIds().isEmpty());

        assertTrue(
                context.candidateDocIds().contains(DOC_ID)
        );
    }

    @Test
    void candidate_shouldContainDocumentSpecs() {

        var result = createResult(
                BASE_SHA,
                D04_SHA,
                List.of(),
                List.of(AUTH_FILE),
                "Added new route"
        );

        var context = candidateService.prepareContext(result);

        var document = context.documents()
                .stream()
                .filter(doc -> DOC_ID.equals(doc.docId()))
                .findFirst()
                .orElseThrow();

        assertNotNull(document.title());
        assertFalse(document.specs().isEmpty());
    }

    @Test
    void duplicateMapping_shouldNotDuplicateDocument() {

        var result = createResult(
                BASE_SHA,
                D01_SHA,
                List.of(DOC_ID),
                List.of(AUTH_FILE, AUTH_FILE),
                "Token expiry changed"
        );

        var context = candidateService.prepareContext(result);

        long count = context.candidateDocIds()
                .stream()
                .filter(DOC_ID::equals)
                .count();

        assertEquals(1L, count);
    }

    @Test
    void sameCommit_shouldReturnEmptyCandidates() {

        var result = createResult(
                BASE_SHA,
                BASE_SHA,
                List.of(),
                List.of(),
                ""
        );

        var context = candidateService.prepareContext(result);

        assertTrue(context.candidateDocIds().isEmpty());
        assertTrue(context.documents().isEmpty());
    }

    @Test
    void unmappedFile_shouldReturnEmptyCandidates() {

        var result = createResult(
                BASE_SHA,
                D04_SHA,
                List.of(),
                List.of("unmapped-test-file.txt"),
                "Changed unmapped file"
        );

        var context = candidateService.prepareContext(result);

        assertTrue(context.candidateDocIds().isEmpty());
        assertFalse(context.changedFiles().isEmpty());
        assertFalse(context.diff().isBlank());
    }

    @Test
    void wrongBase_shouldRejectDocumentContext() {

        var result = createResult(
                "0".repeat(40),
                D04_SHA,
                List.of(),
                List.of(AUTH_FILE),
                "Added route"
        );

        assertThrows(
                IllegalStateException.class,
                () -> candidateService.prepareContext(result)
        );
    }
}
