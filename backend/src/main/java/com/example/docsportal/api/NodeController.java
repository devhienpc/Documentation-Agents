package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.dto.NodeDetailResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/nodes")
public class NodeController {

    private final ProjectQueryRepository projectQueryRepository;

    public NodeController(ProjectQueryRepository projectQueryRepository) {
        this.projectQueryRepository = projectQueryRepository;
    }

    @GetMapping("/{nodeId}")
    public NodeDetailResponse getNodeCalls(
            @PathVariable("nodeId") String nodeId,
            @RequestParam(required = false) Long projectId
    ) {
        String trimmedNodeId = nodeId == null ? "" : nodeId.trim();
        if (trimmedNodeId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "nodeId must not be blank");
        }

        List<ProjectQueryRepository.NodeCallRow> rows =
                projectQueryRepository.findCallsByNodeId(trimmedNodeId, projectId);

        List<NodeDetailResponse.CallItem> outgoing = new ArrayList<>();
        List<NodeDetailResponse.CallItem> incoming = new ArrayList<>();

        for (ProjectQueryRepository.NodeCallRow row : rows) {
            NodeDetailResponse.CallItem item = new NodeDetailResponse.CallItem(
                    row.id(),
                    row.projectId(),
                    row.callerPk(),
                    row.callerNodeId(),
                    row.calleeNodeId(),
                    row.calleePk(),
                    row.analysisStatus()
            );
            if (trimmedNodeId.equals(row.callerNodeId())) {
                outgoing.add(item);
            }
            if (trimmedNodeId.equals(row.calleeNodeId())) {
                incoming.add(item);
            }
        }

        return new NodeDetailResponse(
                trimmedNodeId,
                projectId,
                rows.size(),
                outgoing,
                incoming
        );
    }
}