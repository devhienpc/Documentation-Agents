package com.example.docsportal.dto;

import java.util.List;

public record NodeDetailResponse(
        String nodeId,
        Long projectId,
        int totalCalls,
        List<CallItem> outgoingCalls,
        List<CallItem> incomingCalls
) {
    public record CallItem(
            long id,
            long projectId,
            Long callerPk,
            String callerNodeId,
            String calleeNodeId,
            Long calleePk,
            String analysisStatus
    ) {}
}