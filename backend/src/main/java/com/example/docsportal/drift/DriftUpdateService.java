
package com.example.docsportal.drift;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.JobResult;

import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeoutException;

@Service
public class DriftUpdateService {

    private final Group21Client group21Client;

    public DriftUpdateService(
            Group21Client group21Client
    ) {
        this.group21Client = group21Client;
    }

    public JobResult requestUpdatedDocuments(
            String owner,
            String repo,
            String branch,
            String headSha,
            List<String> changedFiles,
            String expectedDocId
    ) throws TimeoutException, InterruptedException {

        if (owner == null
                || !owner.matches("[A-Za-z0-9-]{1,39}")
                || repo == null
                || !repo.matches("[A-Za-z0-9_.-]{1,100}")
                || ".".equals(repo)
                || "..".equals(repo)) {

            throw new IllegalArgumentException(
                    "Invalid repository context"
            );
        }

        if (headSha == null
                || !headSha.matches("[a-fA-F0-9]{40}")) {

            throw new IllegalArgumentException(
                    "Invalid head commit SHA"
            );
        }

        if (changedFiles == null
                || changedFiles.isEmpty()
                || changedFiles.stream().anyMatch(
                f -> f == null || f.isBlank()
        )) {

            throw new IllegalArgumentException(
                    "changed_files must not be empty"
            );
        }

        if (expectedDocId == null
                || expectedDocId.isBlank()) {

            throw new IllegalArgumentException(
                    "Expected document ID is required"
            );
        }

        String repoUrl = "https://github.com/"
                + owner + "/" + repo;

        AnalyzeRequest request = new AnalyzeRequest(
                repoUrl,
                branch,
                headSha,
                changedFiles
        );

        AnalyzeJobResponse started =
                group21Client.startAnalyze(request);

        if (started == null
                || started.jobId() == null
                || started.jobId().isBlank()) {

            throw new IllegalStateException(
                    "Missing job_id from Group 2.1"
            );
        }

        JobResult result =
                group21Client.pollUntilDone(
                        started.jobId()
                );

        if (result == null
                || !headSha.equalsIgnoreCase(
                result.commitSha()
        )) {

            throw new IllegalStateException(
                    "Group 2.1 returned wrong commit SHA"
            );
        }

        if (!started.jobId().equals(result.jobId())) {
            throw new IllegalStateException(
                    "Group 2.1 returned wrong job ID"
            );
        }

        if (!"done".equalsIgnoreCase(result.status())
                && !"completed".equalsIgnoreCase(
                result.status()
        )) {

            throw new IllegalStateException(
                    "Analysis has not completed"
            );
        }

        long matchedDocuments = result.documents()
                .stream()
                .filter(doc ->
                        expectedDocId.equals(doc.docId())
                )
                .count();

        if (matchedDocuments != 1) {

            throw new IllegalStateException(
                    "Expected exactly one updated document: "
                            + expectedDocId
            );
        }

        return result;
    }
}
