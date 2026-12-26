import { ApiError, apiFetch } from './client';

export interface DriftAlertItem {
  id: number;
  projectId: number;
  alertCode?: string;
  severity: string;
  status: string;
  docId: string;
  docPath?: string;
  nodeId?: string;
  filePath?: string;
  baseCommitSha?: string;
  headCommitSha?: string;
  title: string;
  reason: string;
  createdAt?: string;
  updatedAt?: string;
}

export interface DriftAlertsResult {
  alerts: DriftAlertItem[];
  usingMock: boolean;
}

export const MOCK_DRIFT_ALERTS: DriftAlertItem[] = [
  {
    id: 101,
    projectId: 1,
    alertCode: 'DRIFT_AUTH_LOGIN',
    severity: 'MAJOR_DRIFT',
    status: 'OPEN',
    docId: 'doc_auth_login',
    docPath: 'modules/server/routes/auth.md',
    nodeId: 'fn_server_routes_auth_post_login',
    filePath: 'server/routes/auth.js',
    baseCommitSha: 'e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd',
    headCommitSha: '7f3a91c4d2e1b8a90123456789abcdef12345678',
    title: 'Tài liệu xác thực đăng nhập (POST /login)',
    reason: 'Hàm loginHandler trong server/routes/auth.js đã thay đổi tham số và bổ sung kiểm tra trạng thái khóa tài khoản.',
    createdAt: '2026-12-16T09:30:00Z',
  },
  {
    id: 102,
    projectId: 1,
    alertCode: 'DRIFT_JWT_SIGN',
    severity: 'MINOR_DRIFT',
    status: 'OPEN',
    docId: 'doc_jwt_utils',
    docPath: 'modules/server/utils/jwt.md',
    nodeId: 'fn_server_utils_jwt_sign',
    filePath: 'server/utils/jwt.js',
    baseCommitSha: 'e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd',
    headCommitSha: '7f3a91c4d2e1b8a90123456789abcdef12345678',
    title: 'Tài liệu tạo và xác thực JWT',
    reason: 'Thời hạn token mặc định và claim role đã được cập nhật trong server/utils/jwt.js.',
    createdAt: '2026-12-16T10:15:00Z',
  },
];

interface RawDriftAlertsResponse {
  alerts?: unknown;
}

function normalizeAlerts(raw: unknown): DriftAlertItem[] {
  const list = Array.isArray(raw)
    ? raw
    : raw && typeof raw === 'object' && Array.isArray((raw as RawDriftAlertsResponse).alerts)
      ? (raw as RawDriftAlertsResponse).alerts as unknown[]
      : [];

  return list
    .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
    .map((item) => ({
      id: Number(item.id),
      projectId: Number(item.projectId ?? item.project_id ?? 1),
      alertCode: typeof item.alertCode === 'string' ? item.alertCode : undefined,
      severity: String(item.severity ?? 'DRIFT'),
      status: String(item.status ?? 'OPEN'),
      docId: String(item.docId ?? item.doc_id ?? ''),
      docPath: typeof item.docPath === 'string' ? item.docPath : undefined,
      nodeId: typeof item.nodeId === 'string' ? item.nodeId : undefined,
      filePath: typeof item.filePath === 'string' ? item.filePath : undefined,
      baseCommitSha: typeof item.baseCommitSha === 'string' ? item.baseCommitSha : undefined,
      headCommitSha: typeof item.headCommitSha === 'string' ? item.headCommitSha : undefined,
      title: String(item.title ?? item.docId ?? `Cảnh báo #${item.id}`),
      reason: String(item.reason ?? 'Mã nguồn liên kết với tài liệu này đã có thay đổi mới.'),
      createdAt: typeof item.createdAt === 'string' ? item.createdAt : undefined,
      updatedAt: typeof item.updatedAt === 'string' ? item.updatedAt : undefined,
    }))
    .filter((item) => Number.isFinite(item.id));
}

export async function fetchDriftAlerts(
  projectId: string | number,
  statusFilter?: string,
  signal?: AbortSignal
): Promise<DriftAlertsResult> {
  const query = statusFilter && statusFilter !== 'ALL' ? `?status=${encodeURIComponent(statusFilter)}` : '';
  const id = encodeURIComponent(String(projectId));

  try {
    const data = await apiFetch<unknown>(`/api/v1/projects/${id}/drift-alerts${query}`, { signal });
    return { alerts: normalizeAlerts(data), usingMock: false };
  } catch (err) {
    if (err instanceof ApiError && (err.kind === 'forbidden' || err.kind === 'auth' || err.kind === 'aborted')) {
      throw err;
    }
    if (err instanceof ApiError && err.kind === 'not_found') {
      try {
        const altData = await apiFetch<unknown>(`/api/projects/${id}/drift-alerts${query}`, { signal });
        return { alerts: normalizeAlerts(altData), usingMock: false };
      } catch (altErr) {
        if (
          altErr instanceof ApiError &&
          (altErr.kind === 'forbidden' || altErr.kind === 'auth' || altErr.kind === 'aborted')
        ) {
          throw altErr;
        }
      }
    }
    const filteredMock =
      statusFilter && statusFilter !== 'ALL'
        ? MOCK_DRIFT_ALERTS.filter((a) => a.status.toUpperCase() === statusFilter.toUpperCase())
        : MOCK_DRIFT_ALERTS;
    return { alerts: filteredMock, usingMock: true };
  }
}

export async function refreshDriftAlert(
  projectId: string | number,
  alertId: number,
  isMockMode: boolean
): Promise<void> {
  if (isMockMode) {
    await new Promise((resolve) => setTimeout(resolve, 900));
    return;
  }

  const id = encodeURIComponent(String(projectId));
  try {
    await apiFetch<unknown>(`/api/projects/${id}/drift-alerts/${alertId}/update`, {
      method: 'POST',
    });
  } catch (err) {
    if (err instanceof ApiError && err.kind === 'not_found') {
      await apiFetch<unknown>(`/api/v1/projects/${id}/drift-alerts/${alertId}/update`, {
        method: 'POST',
      });
      return;
    }
    throw err;
  }
}

export async function dismissDriftAlert(
  projectId: string | number,
  alertId: number,
  isMockMode: boolean
): Promise<void> {
  if (isMockMode) {
    await new Promise((resolve) => setTimeout(resolve, 250));
    return;
  }

  const id = encodeURIComponent(String(projectId));
  try {
    await apiFetch<unknown>(`/api/projects/${id}/drift-alerts/${alertId}/dismiss`, {
      method: 'POST',
    });
  } catch (err) {
    if (err instanceof ApiError && err.kind === 'not_found') {
      await apiFetch<unknown>(`/api/v1/projects/${id}/drift-alerts/${alertId}/dismiss`, {
        method: 'POST',
      });
      return;
    }
    throw err;
  }
}

export async function dismissAllMinorDriftAlerts(
  projectId: string | number,
  isMockMode: boolean
): Promise<number> {
  if (isMockMode) {
    await new Promise((resolve) => setTimeout(resolve, 300));
    return MOCK_DRIFT_ALERTS.filter((a) => a.severity.toUpperCase() !== 'MAJOR_DRIFT').length;
  }

  const id = encodeURIComponent(String(projectId));
  try {
    const res = await apiFetch<{ dismissedCount?: number }>(
      `/api/projects/${id}/drift-alerts/dismiss-minor`,
      { method: 'POST' }
    );
    return Number(res?.dismissedCount ?? 0);
  } catch (err) {
    if (err instanceof ApiError && err.kind === 'not_found') {
      const res = await apiFetch<{ dismissedCount?: number }>(
        `/api/v1/projects/${id}/drift-alerts/dismiss-minor`,
        { method: 'POST' }
      );
      return Number(res?.dismissedCount ?? 0);
    }
    throw err;
  }
}
