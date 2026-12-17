
package com.example.docsportal.ingestion;

import com.example.docsportal.client.Group21Client;
import com.example.docsportal.code.CodeSourceService;
import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.code.DriftAnalysisService.DriftResult;
import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.dto.AnalyzeJobResponse;
import com.example.docsportal.dto.AnalyzeRequest;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.search.IndexingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeoutException;

/**
 * Điều phối gọi mock/service 2.1, polling job, nạp kết quả vào MySQL,
 * đồng bộ source_files và lập chỉ mục Qdrant.
 */
@Service
public class AnalysisJobService {

    private static final Logger log =
            LoggerFactory.getLogger(AnalysisJobService.class);

    private final Group21Client group21Client;
    private final IngestionService ingestionService;
    private final CodeSourceService codeSourceService;
    private final IndexingService indexingService;
    private final DriftAnalysisService driftAnalysisService;
    private final ProjectQueryRepository projectQueryRepository;
    private final IngestionRepository ingestionRepository;

    public AnalysisJobService(
            Group21Client group21Client,
            IngestionService ingestionService,
            CodeSourceService codeSourceService,
            IndexingService indexingService,
            DriftAnalysisService driftAnalysisService,
            ProjectQueryRepository projectQueryRepository,
            IngestionRepository ingestionRepository
    ) {
        this.group21Client = group21Client;
        this.ingestionService = ingestionService;
        this.codeSourceService = codeSourceService;
        this.indexingService = indexingService;
        this.driftAnalysisService = driftAnalysisService;
        this.projectQueryRepository = projectQueryRepository;
        this.ingestionRepository = ingestionRepository;
    }

    public record IngestOutcome(
            Long projectId,
            JobResult result,
            List<String> affectedDocIds
    ) {
    }

    public Long runAndIngest(
            String repoUrl,
            String projectName,
            String branch,
            String commitSha
    ) throws TimeoutException, InterruptedException {

        return runAndIngestFull(
                repoUrl,
                projectName,
                branch,
                commitSha
        ).projectId();
    }

    public IngestOutcome runAndIngestFull(
            String repoUrl,
            String projectName,
            String branch,
            String commitSha
    ) throws TimeoutException, InterruptedException {

        // 1. Gọi nhóm 2.1 bắt đầu phân tích.

        AnalyzeJobResponse started = group21Client.startAnalyze(
                new AnalyzeRequest(repoUrl, branch, commitSha)
        );

        if (started == null
                || started.jobId() == null
                || started.jobId().isBlank()) {

            throw new IllegalStateException(
                    "Không nhận được job_id hợp lệ từ 2.1"
            );
        }

        // 2. Chờ kết quả phân tích.

        JobResult result = group21Client.pollUntilDone(
                started.jobId()
        );

        if (result == null
                || result.commitSha() == null
                || result.commitSha().isBlank()) {

            throw new IllegalStateException(
                    "Không nhận được commit_sha hợp lệ từ 2.1"
            );
        }

        String effectiveCommit = result.commitSha();

        // 3. Lấy project và commit cũ trước khi ingestion.

        Long existingProjectId =
                projectQueryRepository.findAllProjects()
                        .stream()
                        .filter(p -> repoUrl != null
                                && repoUrl.equals(p.repoUrl()))
                        .map(ProjectQueryRepository.ProjectRow::id)
                        .findFirst()
                        .orElse(null);

        String baseCommitSha = existingProjectId != null
                ? projectQueryRepository
                .findLatestCommitShaByProjectId(existingProjectId)
                : null;

        // 4. Nạp dữ liệu vào MySQL.
        // Project vẫn ở trạng thái processing.

        Long projectId = ingestionService.ingest(
                repoUrl, projectName, result
        );

        // 5. Đồng bộ source_files theo commit mới.

        codeSourceService.syncRepository(
                projectId, repoUrl, effectiveCommit
        );

        // 6. Kiểm tra Drift giữa commit cũ và commit mới.

        List<String> affectedDocIds = List.of();

        if (baseCommitSha != null
                && !baseCommitSha.isBlank()
                && !baseCommitSha.equals(effectiveCommit)) {

            DriftResult driftResult =
                    driftAnalysisService.analyzeDrift(
                            projectId,
                            repoUrl,
                            baseCommitSha,
                            effectiveCommit
                    );

            affectedDocIds = driftResult.affectedDocIds();

            log.info(
                    "Affected docIds cho projectId={} ({} -> {}): {}",
                    projectId,
                    baseCommitSha,
                    effectiveCommit,
                    affectedDocIds
            );
        }

        // 7. Lập chỉ mục Qdrant.
        // Không bỏ qua lỗi indexing như phiên bản cũ.

        var indexStats = indexingService.indexProject(
                projectId,
                effectiveCommit
        );

        if (indexStats.totalDocuments() == 0
                || indexStats.indexedDocuments()
                != indexStats.totalDocuments()
                || indexStats.totalChunks() == 0
                || !indexStats.failedDocs().isEmpty()) {

            throw new IllegalStateException(
                    "Qdrant indexing is incomplete"
            );
        }

        // 8. TASK 8:
        // Chỉ cập nhật ready và last_analyzed_at
        // sau khi các bước xử lý thành công.

        ingestionRepository.markProjectReady(projectId);

        log.info(
                "Project {} is ready at commit {}. "
                        + "Indexed documents: {}",
                projectId,
                effectiveCommit,
                indexStats.indexedDocuments()
        );

        // 9. Trả kết quả phân tích.

        return new IngestOutcome(
                projectId, result, affectedDocIds
        );
    }
}
