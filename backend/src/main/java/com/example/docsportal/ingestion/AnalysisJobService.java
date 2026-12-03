package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import org.springframework.stereotype.Service;
import java.util.concurrent.TimeoutException;

// Điều phối gọi mock/service 2.1, polling job và nạp kết quả vào MySQL
@Service
public class AnalysisJobService {

    private final Group21Client group21Client;
    private final IngestionService ingestionService;

    public AnalysisJobService(Group21Client group21Client, IngestionService ingestionService) {
        this.group21Client = group21Client;
        this.ingestionService = ingestionService;
    }

    public Long runAndIngest(String repoUrl, String projectName, String branch, String commitSha)
            throws TimeoutException, InterruptedException {
        AnalyzeJobResponse started = group21Client.startAnalyze(new AnalyzeRequest(repoUrl, branch, commitSha));
        if (started == null || started.jobId() == null || started.jobId().isBlank()) {
            throw new IllegalStateException("Không nhận được job_id hợp lệ từ 2.1");
        }
        JobResult result = group21Client.pollUntilDone(started.jobId());
        return ingestionService.ingest(repoUrl, projectName, result);
    }
}