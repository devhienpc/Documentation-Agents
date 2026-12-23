package com.example.docsportal.ingestion;

import com.example.docsportal.domain.IngestionRepository;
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
            ProjectService projectService
    ) {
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
        Long projectId = projectService.findOrCreateProjectId(repoUrl, projectName);
        return ingestWithStats(projectId, result);
    }

    @Transactional
    public IngestionStats ingestWithStats(Long projectId, JobResult result) {
        if (result == null) {
            throw new IllegalArgumentException("JobResult không được null");
        }

        ingestionRepository.upsertAnalysisJob(projectId, result.jobId(), result.commitSha(), "done");
        ingestionRepository.updateProjectAfterIngest(projectId, result.commitSha(), result.jobId());

        List<CodeMapNode> nodes = result.codeMap() != null ? result.codeMap() : List.of();
        List<DocumentDto> documents = result.documents() != null ? result.documents() : List.of();

        Map<String, Long> nodeIdToPk = upsertCodeMapNodes(projectId, nodes);
        int[] callCounts = replaceAndInsertNodeCalls(projectId, nodes, nodeIdToPk);
        int specsCount = upsertDocumentsAndSpecs(projectId, documents);

        saveDriftSnapshots(projectId, result, nodes, documents);

        return new IngestionStats(
                projectId,
                documents.size(),
                nodeIdToPk.size(),
                callCounts[0],
                callCounts[1],
                specsCount
        );
    }

    private Map<String, Long> upsertCodeMapNodes(Long projectId, List<CodeMapNode> nodes) {
        Map<String, Long> nodeIdToPk = new HashMap<>();

        for (CodeMapNode node : nodes) {
            if (node == null || node.nodeId() == null || node.nodeId().isBlank()) {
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
                    endLine
            );

            Long pk = ingestionRepository.findCodeMapNodeId(projectId, node.nodeId());
            if (pk != null) {
                nodeIdToPk.put(node.nodeId(), pk);
            }
        }
        return nodeIdToPk;
    }

    private int[] replaceAndInsertNodeCalls(
            Long projectId,
            List<CodeMapNode> nodes,
            Map<String, Long> nodeIdToPk
    ) {
        ingestionRepository.deleteNodeCallsByProjectId(projectId);
        int total = 0;
        int unresolved = 0;

        for (CodeMapNode node : nodes) {
            if (node == null) {
                continue;
            }
            String callerNodeId = node.nodeId();
            if (callerNodeId == null || callerNodeId.isBlank()) {
                continue;
            }
            Long callerPk = nodeIdToPk.get(callerNodeId);
            List<String> calls = node.calls() != null ? node.calls() : List.of();

            for (String calleeNodeId : calls) {
                if (calleeNodeId == null || calleeNodeId.isBlank()) {
                    continue;
                }
                Long calleePk = nodeIdToPk.get(calleeNodeId);
                boolean resolved = calleePk != null;
                String status = resolved ? STATUS_ANALYZED : STATUS_UNPARSED;
                total++;
                if (!resolved) {
                    unresolved++;
                }

                ingestionRepository.upsertNodeCall(
                        projectId,
                        callerPk,
                        callerNodeId,
                        calleeNodeId,
                        calleePk,
                        status
                );
            }
        }
        return new int[]{total, unresolved};
    }

    private int upsertDocumentsAndSpecs(Long projectId, List<DocumentDto> documents) {
        int insertedSpecs = 0;

        for (DocumentDto doc : documents) {
            if (doc == null || doc.docId() == null || doc.docId().isBlank()) {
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
                    sourceNodeIdsJson
            );

            Long documentPk = ingestionRepository.findDocumentId(projectId, doc.docId());
            if (documentPk == null) {
                continue;
            }

            ingestionRepository.deleteSpecsByDocumentId(documentPk);
            List<SpecItem> specs = doc.specs() != null ? doc.specs() : List.of();
            for (SpecItem spec : specs) {
                if (spec == null || spec.key() == null) {
                    continue;
                }
                ingestionRepository.insertDocSpec(
                        documentPk,
                        spec.key(),
                        spec.value() != null ? spec.value() : ""
                );
                insertedSpecs++;
            }
        }
        return insertedSpecs;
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
            JobResult result,
            List<CodeMapNode> nodes,
            List<DocumentDto> documents
    ) {
        String commitSha = result.commitSha();
        if (commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException("Không thể lưu snapshot khi thiếu commit_sha");
        }

        ingestionRepository.deleteDriftSnapshots(projectId, commitSha);

        for (CodeMapNode node : nodes) {
            if (node == null || node.nodeId() == null || node.nodeId().isBlank()) {
                continue;
            }
            int startLine = node.startLine() != null ? node.startLine() : 0;
            int endLine = node.endLine() != null ? node.endLine() : 0;

            ingestionRepository.insertCodeMapSnapshot(
                    projectId,
                    commitSha,
                    node.nodeId(),
                    node.name(),
                    node.filePath(),
                    startLine,
                    endLine
            );
        }

        for (DocumentDto doc : documents) {
            if (doc == null || doc.docId() == null || doc.docId().isBlank()) {
                continue;
            }
            List<String> sourceNodeIds = doc.sourceNodeIds() != null ? doc.sourceNodeIds() : List.of();
            for (String nodeId : sourceNodeIds) {
                if (nodeId == null || nodeId.isBlank()) {
                    continue;
                }
                ingestionRepository.insertDocSourceNode(projectId, commitSha, doc.docId(), nodeId);
            }
        }
    }
}
