package com.example.docsportal.ingestion;

import com.example.docsportal.domain.IngestionRepository;
import com.example.docsportal.domain.ProjectStatus;
import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import com.example.docsportal.dto.SpecItem;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Nạp dữ liệu JobResultDto  vào MySQL thông qua IngestionRepository.
@Service
public class IngestionService {

    public static final String STATUS_ANALYZED = "analyzed";
    public static final String STATUS_UNPARSED = "unparsed";

    private final IngestionRepository ingestionRepository;
    private final ObjectMapper objectMapper;
    private final ProjectService projectService;

    public IngestionService(
            IngestionRepository ingestionRepository,
            ObjectMapper objectMapper,
            ProjectService projectService) {
        this.ingestionRepository = ingestionRepository;
        this.objectMapper = objectMapper;
        this.projectService = projectService;
    }

    public record IngestionStats(
            Long projectId,
            int documentsCount,
            int nodesCount,
            int totalCalls,
            int unresolvedCalls,
            int specsCount
    ) {
    }

    @Transactional
    public Long ingest(String repoUrl, String projectName, JobResult result) {
        return ingestWithStats(repoUrl, projectName, result).projectId();
    }

    @Transactional
    public IngestionStats ingestWithStats(String repoUrl, String projectName, JobResult result) {
        return ingestWithStats(repoUrl, projectName, result, "main");
    }

    @Transactional
    public IngestionStats ingestWithStats(String repoUrl, String projectName, JobResult result, String branch) {
        if (result == null) {
            throw new IllegalArgumentException("JobResultDto không được null");
        }

        String effectiveBranch = (branch != null && !branch.isBlank()) ? branch.trim() : "main";
        Long projectId = projectService.findOrCreateProjectId(repoUrl, projectName, effectiveBranch, null);

        String jobStatus = (result.status() != null && !result.status().isBlank()) ? result.status() : "done";
        ingestionRepository.upsertAnalysisJob(projectId, result.jobId(), result.commitSha(), jobStatus);
        ingestionRepository.updateProjectAfterIngest(projectId, result.commitSha(), result.jobId());

        return ingestResult(projectId, result);
    }

    @Transactional
    public void ingestAnalysis(long projectId, String jobId, JobResult result) {
        ingestResult(projectId, result);
        ingestionRepository.updateProjectAfterIngest(projectId, result.commitSha(), jobId, ProjectStatus.ANALYZING);
    }

    private IngestionStats ingestResult(long projectId, JobResult result) {
        Map<String, Long> nodeIdToPk = upsertCodeMapNodes(projectId, result.codeMap());
        replaceAndInsertNodeCalls(projectId, result.codeMap(), nodeIdToPk);
        upsertDocumentsAndSpecs(projectId, result.documents());

        saveDriftSnapshots(projectId, result);

        int docsCount = result.documents() != null ? result.documents().size() : 0;
        int specsCount = result.documents() != null
                ? result.documents().stream().mapToInt(d -> d.specs() != null ? d.specs().size() : 0).sum()
                : 0;
        int totalCalls = result.codeMap() != null
                ? result.codeMap().stream().mapToInt(n -> n.calls() != null ? n.calls().size() : 0).sum()
                : 0;
        return new IngestionStats(projectId, docsCount, nodeIdToPk.size(), totalCalls, 0, specsCount);
    }

    private Map<String, Long> upsertCodeMapNodes(Long projectId, List<CodeMapNode> nodes) {
        Map<String, Long> nodeIdToPk = new HashMap<>();

        for (CodeMapNode node : nodes) {
            if (node.nodeId() == null || node.nodeId().isBlank()) {
                continue;
            }
            int startLine = node.startLine() != null ? node.startLine() : 0;
            int endLine = node.endLine() != null ? node.endLine() : 0;

            ingestionRepository.upsertCodeMapNode(
                    projectId,
                    node.nodeId(),
                    node.name(),
                    node.filePath(),
                    startLine,
                    endLine);

            Long pk = ingestionRepository.findCodeMapNodeId(projectId, node.nodeId());
            if (pk != null) {
                nodeIdToPk.put(node.nodeId(), pk);
            }
        }
        return nodeIdToPk;
    }

    private void replaceAndInsertNodeCalls(
            Long projectId,
            List<CodeMapNode> nodes,
            Map<String, Long> nodeIdToPk) {
        ingestionRepository.deleteNodeCallsByProjectId(projectId);

        for (CodeMapNode node : nodes) {
            String callerNodeId = node.nodeId();
            if (callerNodeId == null || callerNodeId.isBlank()) {
                continue;
            }
            Long callerPk = nodeIdToPk.get(callerNodeId);

            for (String calleeNodeId : node.calls()) {
                if (calleeNodeId == null || calleeNodeId.isBlank()) {
                    continue;
                }
                Long calleePk = nodeIdToPk.get(calleeNodeId);
                String status = (calleePk != null) ? STATUS_ANALYZED : STATUS_UNPARSED;

                ingestionRepository.upsertNodeCall(
                        projectId,
                        callerPk,
                        callerNodeId,
                        calleeNodeId,
                        calleePk,
                        status);
            }
        }
    }

    private void upsertDocumentsAndSpecs(Long projectId, List<DocumentDto> documents) {
        for (DocumentDto doc : documents) {
            if (doc.docId() == null || doc.docId().isBlank()) {
                continue;
            }
            String sourceNodeIdsJson = toJsonArray(doc.sourceNodeIds());

            ingestionRepository.upsertDocument(
                    projectId,
                    doc.docId(),
                    doc.title(),
                    doc.path(),
                    doc.markdown(),
                    doc.mermaidDiagram(),
                    sourceNodeIdsJson);

            Long documentPk = ingestionRepository.findDocumentId(projectId, doc.docId());
            if (documentPk == null) {
                continue;
            }

            ingestionRepository.deleteSpecsByDocumentId(documentPk);
            for (SpecItem spec : doc.specs()) {
                if (spec.key() == null) {
                    continue;
                }
                ingestionRepository.insertDocSpec(
                        documentPk,
                        spec.key(),
                        spec.value() != null ? spec.value() : "");
            }
        }
    }

    private String toJsonArray(List<String> items) {
        try {
            return objectMapper.writeValueAsString(items == null ? List.of() : items);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Không thể serialize source_node_ids sang JSON", e);
        }
    }

    private void saveDriftSnapshots(
            Long projectId,
            JobResult result) {
        String commitSha = result.commitSha();

        if (commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException(
                    "Không thể lưu snapshot khi thiếu commit_sha");
        }

        ingestionRepository.deleteDriftSnapshots(
                projectId, commitSha);

        for (CodeMapNode node : result.codeMap()) {
            if (node.nodeId() == null || node.nodeId().isBlank()) {
                continue;
            }

            int startLine = node.startLine() != null
                    ? node.startLine()
                    : 0;

            int endLine = node.endLine() != null
                    ? node.endLine()
                    : 0;

            ingestionRepository.insertCodeMapSnapshot(
                    projectId,
                    commitSha,
                    node.nodeId(),
                    node.name(),
                    node.filePath(),
                    startLine,
                    endLine);
        }

        for (DocumentDto doc : result.documents()) {
            if (doc.docId() == null || doc.docId().isBlank()) {
                continue;
            }

            if (doc.sourceNodeIds() == null) {
                continue;
            }

            for (String nodeId : doc.sourceNodeIds()) {
                if (nodeId == null || nodeId.isBlank()) {
                    continue;
                }

                ingestionRepository.insertDocSourceNode(
                        projectId,
                        commitSha,
                        doc.docId(),
                        nodeId);
            }
        }
    }

}
