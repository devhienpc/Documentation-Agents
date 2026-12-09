package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeoutException;

/**
 * Điều phối gọi mock/service 2.1, polling job, nạp kết quả vào MySQL,
 * đồng bộ source_files và lập chỉ mục Qdrant.
 */
@Service
public class AnalysisJobService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobService.class);

    private final Group21Client group21Client;
    private final IngestionService ingestionService;
    private final CodeSourceService codeSourceService;
    private final IndexingService indexingService;

    public AnalysisJobService(
            Group21Client group21Client,
            IngestionService ingestionService,
            CodeSourceService codeSourceService,
            IndexingService indexingService
    ) {
        this.group21Client = group21Client;
        this.ingestionService = ingestionService;
        this.codeSourceService = codeSourceService;
        this.indexingService = indexingService;
    }

    public record IngestOutcome(Long projectId, JobResult result) {
    }

    public Long runAndIngest(String repoUrl, String projectName, String branch, String commitSha)
            throws TimeoutException, InterruptedException {
        return runAndIngestFull(repoUrl, projectName, branch, commitSha).projectId();
    }

    public IngestOutcome runAndIngestFull(String repoUrl, String projectName, String branch, String commitSha)
            throws TimeoutException, InterruptedException {
        AnalyzeJobResponse started = group21Client.startAnalyze(new AnalyzeRequest(repoUrl, branch, commitSha));
        if (started == null || started.jobId() == null || started.jobId().isBlank()) {
            throw new IllegalStateException("Không nhận được job_id hợp lệ từ 2.1");
        }
        JobResult result = group21Client.pollUntilDone(started.jobId());
        Long projectId = ingestionService.ingest(repoUrl, projectName, result);

        String effectiveCommit = (result.commitSha() != null && !result.commitSha().isBlank())
                ? result.commitSha()
                : commitSha;
        if (effectiveCommit != null && !effectiveCommit.isBlank()) {
            codeSourceService.syncRepository(projectId, repoUrl, effectiveCommit);
            try {
                indexingService.indexProject(projectId, effectiveCommit);
            } catch (Exception ex) {
                log.warn("Không thể lập chỉ mục Qdrant cho projectId={}: {}", projectId, ex.getMessage());
            }
        }

        return new IngestOutcome(projectId, result);
    }
}
