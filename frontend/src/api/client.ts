import type { JobResultData } from '../types/docs';
import {
  clearAuthSession,
  getAuthToken,
  saveRedirectPath,
  UNAUTHORIZED_EVENT,
  type AuthSession,
} from '../utils/authStorage';

const ENV_API_URL: string | undefined = import.meta.env.VITE_API_URL;
const ENV_API_KEY: string | undefined = import.meta.env.VITE_API_KEY;
const ENV_MOCK_AUTH: string | undefined = import.meta.env.VITE_MOCK_AUTH;
const ENV_ENABLE_MOCK_AUTH: string | undefined = import.meta.env.VITE_ENABLE_MOCK_AUTH;

/** Bật chế độ Mock Login trong môi trường dev hoặc khi không tắt qua VITE_ENABLE_MOCK_AUTH=false */
export const IS_MOCK_AUTH_ENABLED: boolean =
  ENV_ENABLE_MOCK_AUTH !== 'false' &&
  (ENV_ENABLE_MOCK_AUTH === 'true' || ENV_MOCK_AUTH === 'true' || import.meta.env.DEV);

/** URL backend Spring Boot dùng cho các API của portal. */
const BASE_URL = ENV_API_URL || 'http://localhost:8080';

/** URL dịch vụ phân tích (Nhóm 2.1 hoặc mock-2.1). Cấu hình qua VITE_API_URL. */
const ANALYZE_BASE_URL = ENV_API_URL || 'http://localhost:3000';

/** Khóa gửi qua header X-API-Key (khớp MOCK_API_KEY của mock-2.1). */
const API_KEY = ENV_API_KEY || 'mock-api-key-example';

export type ApiErrorKind =
  | 'network'
  | 'auth'
  | 'not_found'
  | 'http'
  | 'timeout'
  | 'job_failed'
  | 'aborted';

/**
 * Lỗi gọi API kèm loại lỗi để giao diện hiển thị thông báo dễ hiểu.
 */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status?: number;

  constructor(kind: ApiErrorKind, message: string, status?: number) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
  }
}

/**
 * Hàm fetch dùng chung để gọi REST API tới backend Spring Boot.
 *
 * @param path Đường dẫn endpoint (ví dụ: '/api/health')
 * @param options Tùy chọn RequestInit của fetch
 * @returns Dữ liệu JSON đã được parse
 */
export async function apiFetch<T>(path: string, options: RequestInit = {}): Promise<T> {
  return request<T>(BASE_URL, path, options);
}

async function request<T>(base: string, path: string, options: RequestInit): Promise<T> {
  const token = getAuthToken();
  const headers = new Headers(options.headers);
  if (!headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json');
  }
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }

  let response: Response;
  try {
    response = await fetch(`${base}${path}`, {
      ...options,
      headers,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('aborted', 'Đã hủy yêu cầu.');
    }
    throw new ApiError('network', 'Không kết nối được tới máy chủ phân tích.');
  }

  if (!response.ok) {
    if (response.status === 401) {
      const isAuthEndpoint =
        path.includes('/auth/login') || path.includes('/auth/register');
      if (isAuthEndpoint) {
        throw new ApiError(
          'auth',
          'Email, tên đăng nhập hoặc mật khẩu không chính xác.',
          401
        );
      }
      clearAuthSession();
      if (typeof window !== 'undefined') {
        const currentPath = `${window.location.pathname}${window.location.search}`;
        saveRedirectPath(currentPath);
        window.dispatchEvent(new CustomEvent(UNAUTHORIZED_EVENT));
        if (!window.location.pathname.startsWith('/login')) {
          const target =
            currentPath && !currentPath.startsWith('/login')
              ? `/login?redirect=${encodeURIComponent(currentPath)}`
              : '/login';
          window.location.assign(target);
        }
      }
      throw new ApiError('auth', 'Phiên đăng nhập đã hết hạn hoặc không hợp lệ.', 401);
    }
    if (response.status === 403) {
      throw new ApiError('auth', 'Khóa API không hợp lệ hoặc bị thiếu.', response.status);
    }
    if (response.status === 404) {
      const msg = path.includes('analyze') || path.includes('/jobs/')
        ? 'Không tìm thấy endpoint phân tích.'
        : `Không tìm thấy dữ liệu tại ${path} (HTTP 404).`;
      throw new ApiError('not_found', msg, response.status);
    }
    throw new ApiError(
      'http',
      `Máy chủ phản hồi lỗi ${response.status} ${response.statusText}`.trim(),
      response.status
    );
  }

  return (await response.json()) as T;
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
  error?: string;
};

/**
 * POST /api/projects/analyze: gọi qua Backend Spring Boot để nạp JSON + mã nguồn gốc vào MySQL và Qdrant.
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
 * POST /api/v1/docs/analyze: kích hoạt phân tích repository.
 */
export function startAnalysis(
  repoUrl: string,
  branch: string,
  signal?: AbortSignal
): Promise<AnalyzeResponse> {
  return request<AnalyzeResponse>(ANALYZE_BASE_URL, '/api/v1/docs/analyze', {
    method: 'POST',
    headers: { 'X-API-Key': API_KEY },
    body: JSON.stringify({ repo_url: repoUrl, branch }),
    signal,
  });
}

/**
 * GET /api/v1/docs/jobs/:id: lấy trạng thái hoặc kết quả của job.
 */
export function fetchJob(jobId: string, signal?: AbortSignal): Promise<JobResponse> {
  return request<JobResponse>(
    ANALYZE_BASE_URL,
    `/api/v1/docs/jobs/${encodeURIComponent(jobId)}`,
    {
      headers: { 'X-API-Key': API_KEY },
      signal,
    }
  );
}

/**
 * Tài khoản dev mẫu cho chế độ Mock Login khi backend Auth của Vy chưa chạy.
 */
export const MOCK_DEV_ACCOUNT = {
  username: 'dev@docsportal.local',
  password: 'dev123',
  name: 'minh sang',
  role: 'Developer',
} as const;

interface LoginApiResponse {
  token?: string;
  accessToken?: string;
  user?: { name?: string; username?: string; role?: string };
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
 * Đăng nhập:
 * - Nếu VITE_MOCK_AUTH=true, dùng thẳng tài khoản dev mẫu hoặc tài khoản đã đăng ký cục bộ.
 * - Mặc định thử gọi POST /api/auth/login; nếu backend chưa có endpoint hoặc chưa chạy
 *   (network/404), tự động fallback sang Mock Login.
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
    const isDevAccount =
      (trimmedId === MOCK_DEV_ACCOUNT.username || trimmedId === 'dev') &&
      trimmedPass === MOCK_DEV_ACCOUNT.password;
    if (isDevAccount) {
      return {
        token: 'mock-jwt-token-docs-portal-dev',
        user: {
          name: MOCK_DEV_ACCOUNT.name,
          role: MOCK_DEV_ACCOUNT.role,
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
    await new Promise((resolve) => setTimeout(resolve, 250));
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
        name: data.user?.name ?? data.user?.username ?? data.name ?? trimmedId,
        role: data.user?.role ?? data.role ?? 'Member',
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
  fullName: string,
  identifier: string,
  password: string
): Promise<{ name: string; role: 'VIEWER' }> {
  const trimmedName = fullName.trim();
  const trimmedId = identifier.trim();
  const trimmedPass = password.trim();

  if (!trimmedName || !trimmedId || !trimmedPass) {
    throw new ApiError('http', 'Vui lòng điền đầy đủ họ tên, email/tên đăng nhập và mật khẩu.', 400);
  }

  const runMockRegister = (): { name: string; role: 'VIEWER' } => {
    if (!IS_MOCK_AUTH_ENABLED) {
      throw new ApiError('network', 'Không kết nối được tới máy chủ đăng ký.', 503);
    }
    const existing = loadMockUsers();
    const isDuplicate =
      trimmedId.toLowerCase() === MOCK_DEV_ACCOUNT.username.toLowerCase() ||
      existing.some((u) => u.identifier.toLowerCase() === trimmedId.toLowerCase());
    if (isDuplicate) {
      throw new ApiError('http', 'Email hoặc tên đăng nhập này đã được sử dụng.', 409);
    }
    saveMockUsers([
      ...existing,
      {
        fullName: trimmedName,
        identifier: trimmedId,
        password: trimmedPass,
        role: 'VIEWER',
      },
    ]);
    return { name: trimmedName, role: 'VIEWER' };
  };

  if (ENV_MOCK_AUTH === 'true' || ENV_ENABLE_MOCK_AUTH === 'true') {
    await new Promise((resolve) => setTimeout(resolve, 250));
    return runMockRegister();
  }

  try {
    await request<LoginApiResponse>(BASE_URL, '/api/auth/register', {
      method: 'POST',
      body: JSON.stringify({
        name: trimmedName,
        fullName: trimmedName,
        username: trimmedId,
        email: trimmedId,
        password: trimmedPass,
        role: 'VIEWER',
      }),
    });
    return { name: trimmedName, role: 'VIEWER' };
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
export function describeError(err: unknown): { title: string; detail: string } {
  if (err instanceof ApiError) {
    switch (err.kind) {
      case 'network':
        return {
          title: 'Không kết nối được tới máy chủ phân tích',
          detail:
            'Tài liệu đã phân tích trước đó vẫn xem được. Kiểm tra mock-2.1 hoặc dịch vụ 2.1 đang chạy, rồi bấm Thử lại.',
        };
      case 'auth':
        return {
          title: 'Máy chủ từ chối khóa API',
          detail: 'Đặt VITE_API_KEY khớp với MOCK_API_KEY của máy chủ, rồi bấm Thử lại.',
        };
      case 'not_found':
        return {
          title: 'Không tìm thấy endpoint phân tích',
          detail: 'Kiểm tra VITE_API_URL trỏ tới dịch vụ 2.1 (mặc định http://localhost:3000).',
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
