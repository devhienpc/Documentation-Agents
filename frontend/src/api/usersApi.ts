import { ApiError, apiFetch, MOCK_SAMPLE_ACCOUNTS } from './client';
import { normalizeUserRole, type UserRole } from '../utils/authStorage';

export interface AdminUserItem {
  id: number;
  username: string;
  email: string;
  role: UserRole;
  enabled: boolean;
  createdAt?: string;
}

export interface AdminUsersListResult {
  users: AdminUserItem[];
  usingMock: boolean;
}

const MOCK_ADMIN_USERS: AdminUserItem[] = MOCK_SAMPLE_ACCOUNTS.map((acc) => ({
  id: acc.id,
  username: acc.username,
  email: acc.email,
  role: acc.role,
  enabled: true,
  createdAt: '2026-12-10T08:00:00Z',
}));

function mapUser(raw: Record<string, unknown>): AdminUserItem | null {
  const id = Number(raw.id);
  if (!Number.isFinite(id)) {
    return null;
  }
  return {
    id,
    username: String(raw.username ?? `user-${id}`),
    email: String(raw.email ?? ''),
    role: normalizeUserRole(typeof raw.role === 'string' ? raw.role : 'VIEWER'),
    enabled: typeof raw.enabled === 'boolean' ? raw.enabled : true,
    createdAt:
      typeof raw.created_at === 'string'
        ? raw.created_at
        : typeof raw.createdAt === 'string'
          ? raw.createdAt
          : undefined,
  };
}

export async function fetchAdminUsers(signal?: AbortSignal): Promise<AdminUsersListResult> {
  try {
    const data = await apiFetch<unknown>('/api/users', { signal });
    const list = Array.isArray(data)
      ? data
          .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
          .map(mapUser)
          .filter((item): item is AdminUserItem => item !== null)
      : [];
    return { users: list, usingMock: false };
  } catch (err) {
    if (err instanceof ApiError && (err.kind === 'forbidden' || err.kind === 'auth' || err.kind === 'aborted')) {
      throw err;
    }
    if (err instanceof ApiError && (err.kind === 'not_found' || err.kind === 'network')) {
      return { users: MOCK_ADMIN_USERS, usingMock: true };
    }
    throw err;
  }
}

export async function updateAdminUserRole(
  userId: number,
  role: UserRole,
  usingMock: boolean
): Promise<AdminUserItem | null> {
  if (usingMock) {
    await new Promise((resolve) => setTimeout(resolve, 250));
    return null;
  }
  const updated = await apiFetch<Record<string, unknown>>(`/api/users/${userId}/role`, {
    method: 'PATCH',
    body: JSON.stringify({ role }),
  });
  return updated ? mapUser(updated) : null;
}

export async function updateAdminUserStatus(
  userId: number,
  enabled: boolean,
  usingMock: boolean
): Promise<AdminUserItem | null> {
  if (usingMock) {
    await new Promise((resolve) => setTimeout(resolve, 250));
    return null;
  }
  const updated = await apiFetch<Record<string, unknown>>(`/api/users/${userId}/status`, {
    method: 'PATCH',
    body: JSON.stringify({ enabled }),
  });
  return updated ? mapUser(updated) : null;
}
