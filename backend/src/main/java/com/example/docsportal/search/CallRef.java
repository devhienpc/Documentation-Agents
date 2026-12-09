package com.example.docsportal.search;

/**
 * Thông tin một lời gọi hàm từ node hiện tại sang node đích.
 * Khi {@code callee_pk} trong DB là NULL (node đích chưa được phân tích trong code_map),
 * {@code calleeName} sẽ là {@code null} và {@code resolved} là {@code false}.
 */
public record CallRef(
        String calleeNodeId,
        String calleeName,
        boolean resolved
) {
}
