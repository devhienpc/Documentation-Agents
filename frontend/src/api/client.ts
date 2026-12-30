import type { JobProgress, JobResultData } from '../types/docs';
import { normalizeProgress } from '../utils/analysisProgress';
import {
  getAuthToken,
  normalizeUserRole,
  notifyForbidden,
  notifyUnauthorized,
  type AuthSession,
  type UserRole,
} from '../utils/authStorage';

const ENV_API_URL: string | undefined = import.meta.env.VITE_API_URL;
const ENV_MOCK_AUTH: string | undefined = import.meta.env.VITE_MOCK_AUTH;
const ENV_ENABLE_MOCK_AUTH: string | undefined = import.meta.env.VITE_ENABLE_MOCK_AUTH;

/** Bật chế độ Mock Login trong môi trường dev khi Backend Auth chưa bật. */
export const IS_MOCK_AUTH_ENABLED: boolean =
  ENV_ENABLE_MOCK_AUTH !== 'false' &&
  (ENV_ENABLE_MOCK_AUTH === 'true' || ENV_MOCK_AUTH === 'true' || import.meta.env.DEV);

/** URL backend Spring Boot Nhóm 2.2 dùng cho toàn bộ API của portal. */
export const BASE_URL = ENV_API_URL || 'http://localhost:8080';

export const FORBIDDEN_MESSAGE = 'Bạn không có quyền sử dụng chức năng này';

export type ApiErrorKind =
  | 'network'
  | 'auth'
  | 'forbidden'
  | 'not_found'
  | 'rate_limit'
  | 'already_analyzing'
  | 'http'
  | 'timeout'
  | 'job_failed'
  | 'aborted';

export interface ApiErrorMeta {
  code?: string;
  projectId?: string;
}

/**
 * Lỗi gọi API kèm loại lỗi để giao diện hiển thị thông báo dễ hiểu.
 */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status?: number;
  readonly retryAfterSeconds?: number;
  readonly code?: string;
  readonly projectId?: string;

  constructor(
    kind: ApiErrorKind,
    message: string,
    status?: number,
    retryAfterSeconds?: number,
    meta?: ApiErrorMeta
  ) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
    this.retryAfterSeconds = retryAfterSeconds;
    this.code = meta?.code;
    this.projectId = meta?.projectId;
  }
}

export function parseRetryAfterSeconds(headerValue: string | null | undefined, fallback = 30): number {
  if (!headerValue) {
    return fallback;
  }
  const trimmed = headerValue.trim();
  if (!trimmed) {
    return fallback;
  }
  if (/^\d+$/.test(trimmed)) {
    const parsed = Number.parseInt(trimmed, 10);
    return parsed > 0 ? parsed : fallback;
  }
  const targetMs = Date.parse(trimmed);
  if (!Number.isNaN(targetMs)) {
    const diffSec = Math.ceil((targetMs - Date.now()) / 1000);
    return diffSec > 0 ? diffSec : fallback;
  }
  return fallback;
}

export function buildAuthHeaders(extraHeaders?: HeadersInit, includeJsonContentType = true): Headers {
  const headers = new Headers(extraHeaders);
  if (includeJsonContentType && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  const token = getAuthToken();
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  return headers;
}

export interface ServerErrorDetails {
  message: string;
  code?: string;
  projectId?: string;
}

export async function extractServerErrorDetails(response: Response): Promise<ServerErrorDetails> {
  try {
    const errJson = (await response.json()) as {
      message?: unknown;
      error?: unknown;
      code?: unknown;
      error_code?: unknown;
      project_id?: unknown;
      projectId?: unknown;
    };
    const rawCode = errJson?.code ?? errJson?.error_code ?? errJson?.error;
    const code = typeof rawCode === 'string' && rawCode.trim() ? rawCode.trim() : undefined;
    const rawProjectId = errJson?.project_id ?? errJson?.projectId;
    const projectId =
      rawProjectId !== undefined && rawProjectId !== null && String(rawProjectId).trim()
        ? String(rawProjectId).trim()
        : undefined;
    if (typeof errJson?.message === 'string' && errJson.message.trim()) {
      return { message: errJson.message.trim(), code, projectId };
    }
    if (typeof errJson?.error === 'string' && errJson.error.trim()) {
      return { message: errJson.error.trim(), code, projectId };
    }
    return { message: '', code, projectId };
  } catch {
    // Bỏ qua nếu body lỗi không phải JSON
  }
  return { message: '' };
}

export async function extractServerErrorMessage(response: Response): Promise<string> {
  const details = await extractServerErrorDetails(response);
  return details.message;
}

export interface ApiFetchOptions extends RequestInit {
  /** Không phát sự kiện banner 403 toàn cục khi màn hình gọi API đã tự hiển thị lỗi cục bộ */
  suppressForbiddenBanner?: boolean;
}

export function handleHttpFailure(
  status: number,
  statusText: string,
  path: string,
  serverMsg: string,
  retryAfterHeader?: string | null,
  suppressForbiddenBanner = false,
  meta?: ApiErrorMeta
): never {
  if (status === 401) {
    if (path.includes('/auth/login')) {
      throw new ApiError(
        'auth',
        'Email, tên đăng nhập hoặc mật khẩu không chính xác.',
        401
      );
    }
    if (path.includes('/auth/register')) {
      throw new ApiError(
        'auth',
        serverMsg || 'Không thể đăng ký tài khoản.',
        401
      );
    }
    notifyUnauthorized();
    if (typeof window !== 'undefined' && !window.location.pathname.startsWith('/login')) {
      const currentPath = `${window.location.pathname}${window.location.search}`;
      const target =
        currentPath && !currentPath.startsWith('/login')
          ? `/login?redirect=${encodeURIComponent(currentPath)}`
          : '/login';
      window.location.assign(target);
    }
    throw new ApiError(
      'auth',
      serverMsg || 'Phiên đăng nhập đã hết hạn hoặc không hợp lệ.',
      401
    );
  }

  if (status === 403) {
    const msg = FORBIDDEN_MESSAGE;
    if (!suppressForbiddenBanner) {
      notifyForbidden(serverMsg || msg, path);
    }
    throw new ApiError('forbidden', msg, 403);
  }

  if (
    status === 409 &&
    (meta?.code?.toUpperCase() === 'ALREADY_ANALYZING' ||
      serverMsg.toUpperCase().includes('ALREADY_ANALYZING'))
  ) {
    throw new ApiError(
      'already_analyzing',
      serverMsg || 'Dự án này đang được phân tích.',
      409,
      undefined,
      { code: 'ALREADY_ANALYZING', projectId: meta?.projectId }
    );
  }

  if (status === 429 || status === 503) {
    const retryAfterSeconds = parseRetryAfterSeconds(retryAfterHeader, 30);
    throw new ApiError(
      'rate_limit',
      `Dịch vụ đang bận, thử lại sau ${retryAfterSeconds} giây.`,
      status,
      retryAfterSeconds
    );
  }

  if (status === 404) {
    const msg =
      path.includes('analyze') || path.includes('/jobs/')
        ? 'Không tìm thấy endpoint phân tích.'
        : serverMsg || `Không tìm thấy dữ liệu tại ${path} (HTTP 404).`;
    throw new ApiError('not_found', msg, 404);
  }

  throw new ApiError(
    'http',
    serverMsg || `Máy chủ phản hồi lỗi ${status} ${statusText}`.trim(),
    status
  );
}

/**
 * Hàm fetch dùng chung để gọi REST API tới backend Spring Boot.
 * Tự động gắn Bearer token và xử lý thống nhất lỗi 401/403/404.
 */
export async function apiFetch<T>(path: string, options: ApiFetchOptions = {}): Promise<T> {
  return request<T>(BASE_URL, path, options);
}

async function request<T>(base: string, path: string, options: ApiFetchOptions): Promise<T> {
  const { suppressForbiddenBanner = false, ...fetchOptions } = options;
  const isPublicAuth =
    path.includes('/auth/login') || path.includes('/auth/register');
  const headers = buildAuthHeaders(fetchOptions.headers, true);
  if (isPublicAuth) {
    headers.delete('Authorization');
  }

  let response: Response;
  try {
    response = await fetch(`${base}${path}`, {
      ...fetchOptions,
      headers,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('aborted', 'Đã hủy yêu cầu.');
    }
    throw new ApiError('network', 'Không kết nối được tới máy chủ.');
  }

  if (!response.ok) {
    const details = await extractServerErrorDetails(response);
    handleHttpFailure(
      response.status,
      response.statusText,
      path,
      details.message,
      response.headers?.get?.('Retry-After'),
      suppressForbiddenBanner,
      { code: details.code, projectId: details.projectId }
    );
  }

  if (response.status === 204) {
    return undefined as T;
  }

  const text = await response.text();
  if (!text.trim()) {
    return undefined as T;
  }
  return JSON.parse(text) as T;
}

/** Phản hồi khi gửi yêu cầu phân tích (HTTP 202). */
export interface AnalyzeResponse {
  job_id: string;
  status: string;
}

/** Phản hồi khi hỏi trạng thái job: kết quả đầy đủ khi status là done. */
export type JobResponse = Partial<JobResultData> & {
  job_id: string;
  status: string;
  progress?: JobProgress;
  error?: string | { message?: string };
};

/**
 * POST /api/projects/analyze: gọi qua Backend Spring Boot Nhóm 2.2.
 */
export function analyzeViaBackend(
  repoUrl: string,
  branch: string,
  signal?: AbortSignal
): Promise<JobResponse & { project_id?: number }> {
  return request<JobResponse & { project_id?: number }>(BASE_URL, '/api/projects/analyze', {
    method: 'POST',
    body: JSON.stringify({ repo_url: repoUrl, branch }),
    signal,
  });
}

/**
 * GET /api/projects/jobs/:id: hỏi trạng thái job qua Backend Spring Boot Nhóm 2.2 (nếu backend trả về trạng thái bất đồng bộ).
 */
export function fetchJob(jobId: string, signal?: AbortSignal): Promise<JobResponse> {
  return request<JobResponse>(
    BASE_URL,
    `/api/projects/jobs/${encodeURIComponent(jobId)}`,
    {
      signal,
    }
  );
}

/** Trạng thái phân tích của một project (dùng cho trang /analyze/:projectId). */
export interface ProjectStatusResponse {
  projectId: string;
  name?: string;
  repoUrl?: string;
  branch?: string;
  commitSha?: string;
  status: string;
  jobId?: string;
  progress?: JobProgress;
  errorMessage?: string;
}

function mapProjectStatusPayload(
  projectId: string,
  raw: Record<string, unknown>
): ProjectStatusResponse {
  const rawErr = raw.error ?? raw.error_message ?? raw.errorMessage;
  let errorMessage: string | undefined;
  if (typeof rawErr === 'string' && rawErr.trim()) {
    errorMessage = rawErr.trim();
  } else if (rawErr && typeof rawErr === 'object' && 'message' in rawErr) {
    const m = (rawErr as { message?: unknown }).message;
    if (typeof m === 'string' && m.trim()) {
      errorMessage = m.trim();
    }
  }

  return {
    projectId: String(raw.project_id ?? raw.projectId ?? raw.id ?? projectId),
    name: typeof (raw.display_name ?? raw.displayName ?? raw.name) === 'string'
      ? String(raw.display_name ?? raw.displayName ?? raw.name)
      : undefined,
    repoUrl: typeof (raw.repo_url ?? raw.repoUrl) === 'string'
      ? String(raw.repo_url ?? raw.repoUrl)
      : undefined,
    branch: typeof raw.branch === 'string' ? raw.branch : undefined,
    commitSha: typeof (raw.commit_sha ?? raw.commitSha ?? raw.latest_commit_sha ?? raw.latestCommitSha) === 'string'
      ? String(raw.commit_sha ?? raw.commitSha ?? raw.latest_commit_sha ?? raw.latestCommitSha)
      : undefined,
    status: String(raw.status ?? 'analyzing'),
    jobId: typeof (raw.job_id ?? raw.jobId ?? raw.last_job_id ?? raw.lastJobId) === 'string'
      ? String(raw.job_id ?? raw.jobId ?? raw.last_job_id ?? raw.lastJobId)
      : undefined,
    progress: normalizeProgress(raw.progress ?? raw),
    errorMessage,
  };
}

/**
 * GET /api/projects/:id/status: lấy trạng thái phân tích hiện tại của dự án.
 * Nếu backend chưa bật endpoint /status (404), fallback sang GET /api/projects để đọc status mới nhất.
 */
export async function fetchProjectStatus(
  projectId: string,
  signal?: AbortSignal
): Promise<ProjectStatusResponse> {
  try {
    const raw = await apiFetch<Record<string, unknown>>(
      `/api/projects/${encodeURIComponent(projectId)}/status`,
      { signal }
    );
    return mapProjectStatusPayload(projectId, raw ?? {});
  } catch (err) {
    if (err instanceof ApiError && err.kind === 'not_found') {
      const list = await apiFetch<unknown>('/api/projects', { signal });
      const rows = Array.isArray(list) ? list : [];
      const matched = rows.find(
        (item): item is Record<string, unknown> =>
          Boolean(item && typeof item === 'object') &&
          String((item as Record<string, unknown>).id ?? (item as Record<string, unknown>).project_id ?? '') ===
            String(projectId)
      );
      if (matched) {
        return mapProjectStatusPayload(projectId, matched);
      }
    }
    throw err;
  }
}

export interface MockSampleAccount {
  id: number;
  username: string;
  email: string;
  password: string;
  name: string;
  role: UserRole;
}

/**
 * Danh sách tài khoản mẫu khớp application-dev.yml (VIEWER, DEV, ADMIN) dùng cho Mock Login
 * khi Backend chưa tích hợp module Auth.
 */
export const MOCK_SAMPLE_ACCOUNTS: readonly MockSampleAccount[] = [
  {
    id: 1,
    username: 'dev_viewer',
    email: 'dev_viewer@local.test',
    password: 'Viewer@123',
    name: 'Viewer Demo',
    role: 'VIEWER',
  },
  {
    id: 2,
    username: 'dev_user',
    email: 'dev_user@local.test',
    password: 'Dev@123',
    name: 'Developer Demo',
    role: 'DEV',
  },
  {
    id: 3,
    username: 'dev_admin',
    email: 'dev_admin@local.test',
    password: 'Admin@123',
    name: 'Admin Demo',
    role: 'ADMIN',
  },
] as const;

export const MOCK_DEV_ACCOUNT = MOCK_SAMPLE_ACCOUNTS[1];

interface LoginApiResponse {
  token?: string;
  accessToken?: string;
  user?: {
    id?: number;
    name?: string;
    username?: string;
    email?: string;
    role?: string;
  };
  name?: string;
  role?: string;
}

const MOCK_USERS_STORAGE_KEY = 'docs_portal_mock_users';

interface MockRegisteredUser {
  fullName: string;
  identifier: string;
  password: string;
  role: 'VIEWER';
}

function loadMockUsers(): MockRegisteredUser[] {
  if (typeof window === 'undefined') {
    return [];
  }
  try {
    const raw = window.localStorage.getItem(MOCK_USERS_STORAGE_KEY);
    if (!raw) {
      return [];
    }
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as MockRegisteredUser[]) : [];
  } catch {
    return [];
  }
}

function saveMockUsers(users: MockRegisteredUser[]): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.localStorage.setItem(MOCK_USERS_STORAGE_KEY, JSON.stringify(users));
  } catch {
    // Bỏ qua nếu trình duyệt chặn localStorage
  }
}

/**
 * Đăng nhập qua POST /api/auth/login; nếu backend Auth chưa sẵn sàng (404/network),
 * tự động fallback sang Mock Login (tài khoản mẫu 3 vai trò VIEWER / DEV / ADMIN hoặc tài khoản đã đăng ký cục bộ).
 */
export async function loginRequest(
  identifier: string,
  password: string
): Promise<AuthSession> {
  const trimmedId = identifier.trim();
  const trimmedPass = password.trim();

  if (!trimmedId || !trimmedPass) {
    throw new ApiError('auth', 'Vui lòng nhập đầy đủ email/tên đăng nhập và mật khẩu.', 400);
  }

  const runMockLogin = (): AuthSession => {
    if (!IS_MOCK_AUTH_ENABLED) {
      throw new ApiError('auth', 'Không kết nối được tới máy chủ xác thực.', 503);
    }
    const matched = MOCK_SAMPLE_ACCOUNTS.find(
      (acc) =>
        (acc.username === trimmedId || acc.email === trimmedId) &&
        acc.password === trimmedPass
    );
    if (matched) {
      return {
        token: `mock-jwt-token-${matched.role.toLowerCase()}`,
        user: {
          id: matched.id,
          username: matched.username,
          email: matched.email,
          name: matched.name,
          role: matched.role,
        },
      };
    }

    const registered = loadMockUsers().find(
      (u) =>
        u.identifier.toLowerCase() === trimmedId.toLowerCase() &&
        u.password === trimmedPass
    );
    if (registered) {
      return {
        token: `mock-jwt-token-viewer-${encodeURIComponent(registered.identifier)}`,
        user: {
          name: registered.fullName,
          role: 'VIEWER',
        },
      };
    }

    throw new ApiError(
      'auth',
      'Email, tên đăng nhập hoặc mật khẩu không chính xác.',
      401
    );
  };

  if (ENV_MOCK_AUTH === 'true' || ENV_ENABLE_MOCK_AUTH === 'true') {
    await new Promise((resolve) => setTimeout(resolve, 200));
    return runMockLogin();
  }

  try {
    const data = await request<LoginApiResponse>(BASE_URL, '/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({
        username: trimmedId,
        email: trimmedId,
        password: trimmedPass,
      }),
    });

    const token = data.token ?? data.accessToken;
    if (!token) {
      throw new ApiError('auth', 'Máy chủ không trả về token xác thực.', 500);
    }

    return {
      token,
      user: {
        id: data.user?.id,
        username: data.user?.username,
        email: data.user?.email,
        name: data.user?.name ?? data.user?.username ?? data.name ?? trimmedId,
        role: normalizeUserRole(data.user?.role ?? data.role),
      },
    };
  } catch (err) {
    if (err instanceof ApiError && (err.kind === 'network' || err.kind === 'not_found')) {
      return runMockLogin();
    }
    throw err;
  }
}

/**
 * Đăng ký tài khoản mới với vai trò mặc định luôn là 'VIEWER'.
 * Fallback sang lưu mock user trong localStorage nếu backend chưa bật endpoint /api/auth/register.
 */
export async function registerRequest(
  username: string,
  email: string,
  password: string
): Promise<{ name: string; role: 'VIEWER' }> {
  const trimmedUsername = username.trim();
  const trimmedEmail = email.trim();
  const trimmedPass = password.trim();

  if (!trimmedUsername || !trimmedEmail || !trimmedPass) {
    throw new ApiError('http', 'Vui lòng điền đầy đủ tên đăng nhập, email và mật khẩu.', 400);
  }

  const runMockRegister = (): { name: string; role: 'VIEWER' } => {
    if (!IS_MOCK_AUTH_ENABLED) {
      throw new ApiError('network', 'Không kết nối được tới máy chủ đăng ký.', 503);
    }
    const existing = loadMockUsers();
    const isDuplicate =
      MOCK_SAMPLE_ACCOUNTS.some(
        (acc) =>
          acc.username.toLowerCase() === trimmedUsername.toLowerCase() ||
          acc.email.toLowerCase() === trimmedEmail.toLowerCase()
      ) ||
      existing.some(
        (u) =>
          u.identifier.toLowerCase() === trimmedUsername.toLowerCase() ||
          u.identifier.toLowerCase() === trimmedEmail.toLowerCase()
      );
    if (isDuplicate) {
      throw new ApiError('http', 'Tên đăng nhập hoặc email này đã được sử dụng.', 409);
    }
    saveMockUsers([
      ...existing,
      {
        fullName: trimmedUsername,
        identifier: trimmedEmail,
        password: trimmedPass,
        role: 'VIEWER',
      },
      {
        fullName: trimmedUsername,
        identifier: trimmedUsername,
        password: trimmedPass,
        role: 'VIEWER',
      },
    ]);
    return { name: trimmedUsername, role: 'VIEWER' };
  };

  if (ENV_MOCK_AUTH === 'true' || ENV_ENABLE_MOCK_AUTH === 'true') {
    await new Promise((resolve) => setTimeout(resolve, 250));
    return runMockRegister();
  }

  try {
    await request<LoginApiResponse>(BASE_URL, '/api/auth/register', {
      method: 'POST',
      body: JSON.stringify({
        username: trimmedUsername,
        email: trimmedEmail,
        password: trimmedPass,
      }),
    });
    return { name: trimmedUsername, role: 'VIEWER' };
  } catch (err) {
    if (err instanceof ApiError && (err.kind === 'network' || err.kind === 'not_found')) {
      return runMockRegister();
    }
    throw err;
  }
}

/**
 * Chuyển lỗi bất kỳ thành thông báo tiếng Việt: chuyện gì xảy ra và bước tiếp theo.
 */
export function describeError(err: unknown): {
  title: string;
  detail: string;
  retryAfterSeconds?: number;
} {
  if (err instanceof ApiError) {
    switch (err.kind) {
      case 'network':
        return {
          title: 'Không kết nối được tới máy chủ phân tích',
          detail:
            'Tài liệu đã phân tích trước đó vẫn xem được. Kiểm tra Backend đang chạy, rồi bấm Thử lại.',
        };
      case 'rate_limit': {
        const seconds = err.retryAfterSeconds ?? 30;
        return {
          title: 'Dịch vụ đang bận',
          detail: `Dịch vụ đang bận, thử lại sau ${seconds} giây.`,
          retryAfterSeconds: seconds,
        };
      }
      case 'already_analyzing':
        return {
          title: 'Dự án đang được phân tích',
          detail:
            err.message ||
            'Dự án này đang được phân tích. Đang chuyển sang trang theo dõi tiến trình.',
        };
      case 'forbidden':
        return {
          title: 'Từ chối quyền truy cập (HTTP 403)',
          detail: err.message || FORBIDDEN_MESSAGE,
        };
      case 'auth':
        return {
          title: 'Yêu cầu xác thực không hợp lệ',
          detail: err.message || 'Vui lòng đăng nhập lại.',
        };
      case 'not_found':
        return {
          title: 'Không tìm thấy endpoint phân tích',
          detail: 'Kiểm tra VITE_API_URL trỏ tới Backend (mặc định http://localhost:8080).',
        };
      case 'timeout':
        return {
          title: 'Phân tích mất quá nhiều thời gian',
          detail: 'Job vẫn có thể đang chạy ở máy chủ. Bấm Thử lại để gửi yêu cầu mới.',
        };
      case 'job_failed':
        return {
          title: 'Phân tích repository thất bại',
          detail: err.message || 'Kiểm tra link có công khai không, rồi bấm Thử lại.',
        };
      case 'aborted':
        return { title: 'Đã hủy phân tích', detail: 'Bấm Phân tích để bắt đầu lại.' };
      default:
        return { title: 'Máy chủ phân tích trả về lỗi', detail: `${err.message}. Bấm Thử lại.` };
    }
  }
  return {
    title: 'Phân tích chưa hoàn tất',
    detail: 'Bấm Thử lại. Nếu lỗi lặp lại, báo cho người phụ trách backend.',
  };
}
