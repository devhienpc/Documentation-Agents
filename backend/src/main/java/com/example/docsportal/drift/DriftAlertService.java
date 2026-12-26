package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.dto.DriftAlertDto;
import com.example.docsportal.dto.DriftClassificationResult;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class DriftAlertService {

    private final DriftAlertRepository driftAlertRepository;

    public DriftAlertService(
            DriftAlertRepository driftAlertRepository
    ) {
        this.driftAlertRepository = driftAlertRepository;
    }

    // Chức năng đọc cảnh báo hiện có
    public List<DriftAlertDto> getAlertsByProject(
            Long projectId,
            String status
    ) {
        return driftAlertRepository.findByProjectId(
                projectId,
                status
        );
    }

    @Transactional
    public boolean dismissMinorAlert(long projectId, long alertId) {
        return driftAlertRepository.dismissMinorAlert(projectId, alertId) > 0;
    }

    @Transactional
    public int dismissAllMinorAlerts(long projectId) {
        return driftAlertRepository.dismissAllOpenMinorAlerts(projectId);
    }

    // Lưu kết quả phân loại Drift
    @Transactional
    public void saveClassification(
            long projectId,
            String baseSha,
            String headSha,
            List<String> candidateDocIds,
            DriftClassificationResult result
    ) {

        if (result == null
                || result.driftStatus() == null
                || result.affectedDocIds() == null
                || result.reason() == null
                || result.reason().isBlank()
                || candidateDocIds == null) {

            throw new IllegalArgumentException(
                    "Invalid drift classification result"
            );
        }

        if (baseSha == null
                || headSha == null
                || !baseSha.matches("[0-9a-fA-F]{40}")
                || !headSha.matches("[0-9a-fA-F]{40}")) {

            throw new IllegalArgumentException(
                    "Invalid commit SHA"
            );
        }

        baseSha = baseSha.toLowerCase(Locale.ROOT);
        headSha = headSha.toLowerCase(Locale.ROOT);

        String status = result.driftStatus()
                .trim()
                .toLowerCase(Locale.ROOT);

        String severity = switch (status) {
            case "major_drift" -> "MAJOR_DRIFT";
            case "minor", "minor_drift" -> "MINOR_DRIFT";
            case "no_change" -> "NO_CHANGE";
            default -> throw new IllegalArgumentException(
                    "Unknown drift status: " + status
            );
        };

        Set<String> docIds = new LinkedHashSet<>(
                result.affectedDocIds()
        );

        // Không tạo cảnh báo nếu tài liệu không thay đổi
        if ("NO_CHANGE".equals(severity)) {

            if (!docIds.isEmpty()) {
                throw new IllegalArgumentException(
                        "no_change must have empty affected_doc_ids"
                );
            }

            return;
        }

        if (docIds.isEmpty()) {
            throw new IllegalArgumentException(
                    "Drift result must contain affected documents"
            );
        }

        if (baseSha.equals(headSha)) {
            throw new IllegalArgumentException(
                    "Identical commits cannot contain drift"
            );
        }

        // Không cập nhật tài liệu thuộc phiên bản khác
        if (!driftAlertRepository.lockProjectAtBase(
                projectId, baseSha
        )) {
            throw new IllegalStateException(
                    "Project documents do not match base commit"
            );
        }

        // Kiểm tra toàn bộ doc ID trước khi lưu
        for (String docId : docIds) {

            if (docId == null
                    || docId.isBlank()
                    || !candidateDocIds.contains(docId)
                    || !driftAlertRepository.documentExists(
                    projectId, docId
            )) {

                throw new IllegalArgumentException(
                        "Invalid affected document: " + docId
                );
            }
        }

        // Lưu một cảnh báo cho mỗi tài liệu
        for (String docId : docIds) {

            String alertCode = generateAlertCode(
                    projectId,
                    baseSha,
                    headSha,
                    docId
            );

            driftAlertRepository.upsertAlert(
                    projectId,
                    alertCode,
                    severity,
                    docId,
                    baseSha,
                    headSha,
                    result.reason()
            );

            // Tự động đóng các cảnh báo MINOR cũ hơn trên cùng tài liệu để tránh tích tụ qua nhiều commit
            driftAlertRepository.supersedeOpenMinorAlertsForDoc(
                    projectId,
                    docId,
                    alertCode
            );

            // Chỉ major_drift mới đánh dấu stale
            if ("MAJOR_DRIFT".equals(severity)) {

                driftAlertRepository.markDocumentStale(
                        projectId,
                        docId,
                        result.reason()
                );
            }
        }
    }

    // Sinh mã cảnh báo cố định, chống tạo trùng
    private String generateAlertCode(
            long projectId,
            String baseSha,
            String headSha,
            String docId
    ) {

        String input = projectId
                + "|" + baseSha
                + "|" + headSha
                + "|" + docId;

        try {

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    input.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException ex) {

            throw new IllegalStateException(
                    "Cannot generate drift alert code",
                    ex
            );
        }
    }
}