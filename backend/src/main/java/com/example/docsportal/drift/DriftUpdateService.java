package com.example.docsportal.drift;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeoutException;

@Service
public class DriftUpdateService {

    private final Group21Client group21Client;

    public DriftUpdateService(Group21Client group21Client) {
        this.group21Client = group21Client;
    }

    public String startUpdate(String owner, String repo, String branch,
                              String headSha, List<String> changedFiles) {
        if (owner == null || !owner.matches("[A-Za-z0-9-]{1,39}")
                || repo == null || !repo.matches("[A-Za-z0-9_.-]{1,100}")
                || ".".equals(repo) || "..".equals(repo)) {
            throw new IllegalArgumentException("Invalid repository context");
        }
        if (headSha == null || !headSha.matches("[a-fA-F0-9]{40}")) {
            throw new IllegalArgumentException("Invalid head commit SHA");
        }
        if (branch == null || branch.isBlank()) {
            throw new IllegalArgumentException("Missing source branch");
        }

        List<String> files = changedFiles == null ? List.of() : changedFiles;
        if (files.stream().anyMatch(file -> file == null || file.isBlank())) {
            throw new IllegalArgumentException("changed_files must not contain blank items");
        }

        String repoUrl = "https://github.com/" + owner + "/" + repo;
        var started = group21Client.startAnalyze(new AnalyzeRequest(repoUrl, branch, headSha, files));
        if (started == null || started.jobId() == null || started.jobId().isBlank()) {
            throw new IllegalStateException("Missing job_id from Group 2.1");
        }
        return started.jobId();
    }

    public JobResult awaitUpdate(String jobId, String headSha, List<String> expectedDocIds)
            throws TimeoutException, InterruptedException {
        JobResult result = group21Client.pollUntilDone(jobId);
        if (result == null || !headSha.equalsIgnoreCase(result.commitSha())) {
            throw new IllegalStateException("Group 2.1 returned wrong commit SHA");
        }
        if (!jobId.equals(result.jobId())) {
            throw new IllegalStateException("Group 2.1 returned wrong job ID");
        }
        if (!"done".equalsIgnoreCase(result.status()) && !"completed".equalsIgnoreCase(result.status())) {
            throw new IllegalStateException("Analysis has not completed");
        }
        for (String docId : expectedDocIds) {
            long matched = result.documents() == null ? 0 : result.documents().stream()
                    .filter(doc -> docId.equals(doc.docId()))
                    .count();
            if (matched != 1) {
                throw new IllegalStateException("Expected exactly one updated document: " + docId);
            }
        }
        return result;
    }

    public JobResult requestUpdatedDocuments(String owner, String repo, String branch,
                                             String headSha, List<String> changedFiles,
                                             String expectedDocId)
            throws TimeoutException, InterruptedException {
        String jobId = startUpdate(owner, repo, branch, headSha, changedFiles);
        List<String> expectedDocIds = expectedDocId == null || expectedDocId.isBlank()
                ? List.of() : List.of(expectedDocId);
        return awaitUpdate(jobId, headSha, expectedDocIds);
    }
}
