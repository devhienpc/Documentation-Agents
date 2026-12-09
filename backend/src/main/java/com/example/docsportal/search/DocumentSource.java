package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Nguồn cung cấp danh sách tài liệu và bản đồ mã nguồn (code_map) cho module lập chỉ mục và tìm kiếm.
 */
public interface DocumentSource {

    /**
     * Tải danh sách tài liệu của một dự án tại commit cụ thể.
     */
    List<DocumentDto> loadDocuments(Long projectId, String commitSha);

    /**
     * Tải danh sách node trong code_map của một dự án tại commit cụ thể.
     */
    List<CodeMapNode> loadNodes(Long projectId, String commitSha);

    /**
     * Tải bản đồ các lời gọi hàm (theo {@code caller_node_id}) kèm trạng thái {@code resolved}.
     * Bản mặc định suy ra trạng thái {@code resolved} bằng cách đối chiếu danh sách node từ {@link #loadNodes}.
     */
    default Map<String, List<CallRef>> loadNodeCalls(Long projectId, String commitSha) {
        List<CodeMapNode> nodes = loadNodes(projectId, commitSha);
        Map<String, CodeMapNode> nodeMap = nodes.stream()
                .filter(n -> n != null && n.nodeId() != null)
                .collect(Collectors.toMap(CodeMapNode::nodeId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        Map<String, List<CallRef>> result = new LinkedHashMap<>();
        for (CodeMapNode node : nodeMap.values()) {
            List<CallRef> callRefs = new ArrayList<>();
            if (node.calls() != null) {
                for (String calleeId : node.calls()) {
                    if (calleeId == null || calleeId.isBlank()) {
                        continue;
                    }
                    CodeMapNode target = nodeMap.get(calleeId);
                    if (target != null) {
                        callRefs.add(new CallRef(calleeId, target.name(), true));
                    } else {
                        callRefs.add(new CallRef(calleeId, null, false));
                    }
                }
            }
            result.put(node.nodeId(), List.copyOf(callRefs));
        }
        return result;
    }

    /**
     * Truy xuất {@code commit_sha} mới nhất của dự án khi bên gọi không truyền tường minh.
     */
    default Optional<String> resolveLatestCommitSha(Long projectId) {
        return Optional.empty();
    }
}
