
package com.example.docsportal.drift;

import com.example.docsportal.code.DriftAnalysisService;
import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.dto.DriftClassificationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

@Service
public class DriftClassificationService {

    private final DriftInputAdapter inputAdapter;
    private final DriftClassifier classifier;
    private final DriftAlertService alertService;
    private final DriftAlertRepository alertRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public DriftClassificationService(
            DriftInputAdapter inputAdapter,
            DriftClassifier classifier,
            DriftAlertService alertService,
            DriftAlertRepository alertRepository,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate
    ) {
        this.inputAdapter = inputAdapter;
        this.classifier = classifier;
        this.alertService = alertService;
        this.alertRepository = alertRepository;
        this.objectMapper = objectMapper;
        this.transactionTemplate = transactionTemplate;
    }

    public DriftResult classifyAndSave(
            DriftAnalysisService.DriftResult analysis
    ) {
        return classifyAndSave(
                analysis, null, null, null
        );
    }

    public DriftResult classifyAndSave(
            DriftAnalysisService.DriftResult analysis,
            String owner,
            String repo,
            String branch
    ) {
        DriftInput input = inputAdapter.build(analysis);

        DriftResult result = classifier.classify(input);

        if (result == null
                || !result.valid()
                || result.status() == null) {

            throw new IllegalStateException(
                    "Drift classification failed: "
                            + (result == null
                            ? "Empty result"
                            : result.error())
            );
        }

        List<String> candidateIds = input.relatedDocs()
                .stream()
                .map(DocContext::docId)
                .distinct()
                .toList();

        if (result.status() == DriftStatus.MAJOR_DRIFT) {

            final String changedFilesJson;

            try {
                changedFilesJson = objectMapper
                        .writeValueAsString(
                                analysis.changedFiles()
                        );
            } catch (Exception ex) {
                throw new IllegalStateException(
                        "Cannot serialize changed files",
                        ex
                );
            }

            transactionTemplate.executeWithoutResult(tx -> {

                alertService.saveClassification(
                        analysis.projectId(),
                        analysis.baseCommitSha(),
                        analysis.headCommitSha(),
                        candidateIds,
                        new DriftClassificationResult(
                                result.status().jsonValue(),
                                result.affectedDocIds(),
                                result.reason()
                        )
                );

                if (owner != null && repo != null) {

                    alertRepository.saveUpdateContext(
                            analysis.projectId(),
                            analysis.baseCommitSha(),
                            analysis.headCommitSha(),
                            owner,
                            repo,
                            branch,
                            changedFilesJson
                    );
                }

                // Lưu thêm các tài liệu còn lại bị chạm trong diff dưới dạng MINOR để người dùng thấy đầy đủ thay đổi
                List<String> remainingDocs = candidateIds.stream()
                        .filter(id -> !result.affectedDocIds().contains(id))
                        .filter(id -> !"doc_overview".equals(id))
                        .distinct()
                        .toList();
                if (!remainingDocs.isEmpty()) {
                    String shortHead = analysis.headCommitSha() != null
                            ? analysis.headCommitSha().substring(0, Math.min(7, analysis.headCommitSha().length()))
                            : "";
                    alertService.saveClassification(
                            analysis.projectId(),
                            analysis.baseCommitSha(),
                            analysis.headCommitSha(),
                            candidateIds,
                            new DriftClassificationResult(
                                    "minor",
                                    remainingDocs,
                                    "Tệp mã nguồn của tài liệu này có thay đổi nhỏ trong commit "
                                            + shortHead + ", không cần cập nhật lại."
                            )
                    );
                }
            });
        }
        if ("minor".equals(result.status().jsonValue())
                || "minor_drift".equals(result.status().jsonValue())) {

            List<String> noticeIds = result.affectedDocIds();

            if (noticeIds == null || noticeIds.isEmpty()) {
                noticeIds = analysis.affectedDocIds().stream()
                        .filter(candidateIds::contains)
                        .filter(id -> !"doc_overview".equals(id))
                        .distinct()
                        .toList();
            }

            if (noticeIds.isEmpty()) {
                noticeIds = candidateIds.stream()
                        .filter(id -> !"doc_overview".equals(id))
                        .distinct()
                        .toList();
            }

            if (!noticeIds.isEmpty()) {
                alertService.saveClassification(
                        analysis.projectId(),
                        analysis.baseCommitSha(),
                        analysis.headCommitSha(),
                        candidateIds,
                        new DriftClassificationResult(
                                "minor",
                                noticeIds,
                                result.reason()
                        )
                );
            }
        }

        return result;
    }
}
