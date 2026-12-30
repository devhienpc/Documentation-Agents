import type { DriftAlertItem } from '../api/driftApi';
import type { DriftAlert } from '../types/docs';

/**
 * Dữ liệu mock test độc lập gồm 1 cảnh báo MAJOR_DRIFT và 1 cảnh báo MINOR_DRIFT (status: OPEN),
 * khớp 100% kiểu DriftAlertItem trả về từ GET /api/v1/projects/:id/drift-alerts.
 */
export const MOCK_DRIFT_ALERT_ITEMS: DriftAlertItem[] = [
  {
    id: 201,
    projectId: 1,
    alertCode: 'DRIFT_MAJOR_AUTH_LOGIN',
    severity: 'MAJOR_DRIFT',
    status: 'OPEN',
    docId: 'doc_fn_server_routes_auth_post_api_auth_login',
    docPath: 'functions/server/routes/auth.js/POST_api_auth_login.md',
    nodeId: 'fn_server_routes_auth_post_api_auth_login',
    filePath: 'server/routes/auth.js',
    baseCommitSha: 'e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd',
    headCommitSha: '7f3a91c4d2e1b8a90123456789abcdef12345678',
    title: 'POST /api/auth/login',
    reason:
      'Thay đổi luồng kiểm tra mật khẩu và bổ sung khóa tài khoản khi sai quá 5 lần tại server/routes/auth.js.',
    createdAt: '2026-12-28T10:00:00Z',
    updatedAt: '2026-12-28T10:00:00Z',
  },
  {
    id: 202,
    projectId: 1,
    alertCode: 'DRIFT_MINOR_GET_TOKEN',
    severity: 'MINOR_DRIFT',
    status: 'OPEN',
    docId: 'doc_fn_src_api_client_get_token',
    docPath: 'functions/src/api/client.js/getToken.md',
    nodeId: 'fn_src_api_client_get_token',
    filePath: 'src/api/client.js',
    baseCommitSha: 'e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd',
    headCommitSha: '7f3a91c4d2e1b8a90123456789abcdef12345678',
    title: 'Hàm lấy token xác thực (getToken)',
    reason:
      'Chỉnh sửa comment mô tả và tên biến cục bộ trong getToken, không thay đổi hành vi API.',
    createdAt: '2026-12-28T10:05:00Z',
    updatedAt: '2026-12-28T10:05:00Z',
  },
];

/**
 * Chuyển danh sách DriftAlertItem (chỉ giữ MAJOR_DRIFT ở trạng thái OPEN) sang kiểu DriftAlert của DocTree.
 */
export function mapMajorAlertsToDocTree(items: DriftAlertItem[]): DriftAlert[] {
  return items
    .filter(
      (item) =>
        item.status.toUpperCase() === 'OPEN' &&
        item.severity.toUpperCase() === 'MAJOR_DRIFT'
    )
    .map((item) => ({
      docId: item.docId,
      docPath: item.docPath,
      isStale: true,
      reason: item.reason,
      detectedAt: item.createdAt,
      filePath: item.filePath,
    }));
}

/** Dữ liệu mock kiểu DriftAlert tương ứng dùng cho test DocTree. */
export const MOCK_DOC_TREE_DRIFT_ALERTS: DriftAlert[] =
  mapMajorAlertsToDocTree(MOCK_DRIFT_ALERT_ITEMS);
