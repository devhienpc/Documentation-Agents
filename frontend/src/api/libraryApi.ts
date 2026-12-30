import { ApiError, apiFetch } from './client';
import { MOCK_LIBRARY_PROJECTS, type LibraryProject } from '../data/mockLibraryData';
import { normalizeProgress } from '../utils/analysisProgress';

export interface LibraryFetchResult {
  projects: LibraryProject[];
  usingMock: boolean;
}

export function normalizeGithubRepoUrl(rawUrl: string): string {
  return rawUrl
    .trim()
    .toLowerCase()
    .replace(/^http:\/\//, 'https://')
    .replace(/\/+$/, '')
    .replace(/\.git$/, '');
}

function mapProjectItem(raw: Record<string, unknown>): LibraryProject | null {
  const rawId = raw.projectId ?? raw.project_id ?? raw.id;
  if (rawId === undefined || rawId === null) {
    return null;
  }
  const projectId = String(rawId);
  const name = String(raw.display_name ?? raw.displayName ?? raw.name ?? `Dự án #${projectId}`);
  const repoUrl = String(raw.repo_url ?? raw.repoUrl ?? '');
  const branch = String(raw.branch ?? 'main');
  const commitSha = String(
    raw.commit_sha ??
      raw.commitSha ??
      raw.latest_commit_sha ??
      raw.latestCommitSha ??
      raw.commit ??
      raw.last_commit ??
      raw.lastCommit ??
      ''
  ).trim();
  const analyzedAt = String(raw.analyzed_at ?? raw.analyzedAt ?? raw.updated_at ?? raw.updatedAt ?? '');
  const totalDocs = Number(raw.total_docs ?? raw.totalDocs ?? 0);
  const staleCount = Number(raw.stale_count ?? raw.staleCount ?? 0);
  const status = typeof raw.status === 'string' ? raw.status : undefined;
  const progress = normalizeProgress(raw.progress ?? raw);

  return {
    projectId,
    name,
    repoUrl,
    branch,
    commitSha,
    analyzedAt,
    totalDocs: Number.isFinite(totalDocs) ? totalDocs : 0,
    staleCount: Number.isFinite(staleCount) ? staleCount : 0,
    status,
    progress,
  };
}

function extractProjectArray(payload: unknown): LibraryProject[] {
  const list = Array.isArray(payload)
    ? payload
    : payload && typeof payload === 'object' && Array.isArray((payload as { projects?: unknown }).projects)
      ? (payload as { projects: unknown[] }).projects
      : [];

  return list
    .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
    .map(mapProjectItem)
    .filter((item): item is LibraryProject => item !== null);
}

/**
 * Lấy danh sách dự án trong Kho:
 * - Ưu tiên GET /api/library
 * - Nếu chưa có /api/library (404), fallback sang GET /api/projects (đang có trên backend)
 * - Lỗi 403 / 401 được ném thẳng ra ngoài để RBAC xử lý, không nuốt lỗi.
 * - Chỉ fallback sang MOCK_LIBRARY_PROJECTS khi backend không kết nối được.
 */
export async function fetchLibraryProjects(signal?: AbortSignal): Promise<LibraryFetchResult> {
  try {
    const data = await apiFetch<unknown>('/api/library', { signal });
    return { projects: extractProjectArray(data), usingMock: false };
  } catch (err) {
    if (err instanceof ApiError && (err.kind === 'forbidden' || err.kind === 'auth' || err.kind === 'aborted')) {
      throw err;
    }
    if (err instanceof ApiError && err.kind === 'not_found') {
      try {
        const projectsData = await apiFetch<unknown>('/api/projects', { signal });
        return { projects: extractProjectArray(projectsData), usingMock: false };
      } catch (innerErr) {
        if (
          innerErr instanceof ApiError &&
          (innerErr.kind === 'forbidden' || innerErr.kind === 'auth' || innerErr.kind === 'aborted')
        ) {
          throw innerErr;
        }
      }
    }
    return { projects: MOCK_LIBRARY_PROJECTS, usingMock: true };
  }
}

export function findDuplicateLibraryProject(
  repoUrl: string,
  projects: LibraryProject[]
): LibraryProject | undefined {
  const target = normalizeGithubRepoUrl(repoUrl);
  if (!target) {
    return undefined;
  }
  return projects.find((project) => normalizeGithubRepoUrl(project.repoUrl) === target);
}

/**
 * Xóa một repository khỏi Kho qua DELETE /api/projects/{id}.
 * - Lỗi 403 Forbidden được ném qua ApiError('forbidden', ...) kèm sự kiện RBAC toàn cục.
 * - Khi đang dùng dữ liệu mẫu cục bộ (usingMock = true), mô phỏng độ trễ ngắn.
 */
export async function deleteLibraryProject(
  projectId: string,
  usingMock = false
): Promise<void> {
  if (usingMock) {
    await new Promise((resolve) => setTimeout(resolve, 450));
    return;
  }
  await apiFetch<void>(`/api/projects/${encodeURIComponent(projectId)}`, {
    method: 'DELETE',
    suppressForbiddenBanner: true,
  });
}
