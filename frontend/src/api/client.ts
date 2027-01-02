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
import { reportApiReachable, reportNetworkFailure } from '../utils/networkStatus';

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

/**
 * Loại lời gọi API dùng để cấu hình thời gian chờ (timeout) mặc định.
 * - `default`: 15 giây (Kho, lấy trạng thái tiến trình, cảnh báo, quản trị, mã nguồn...)
 * - `chat`: 75 giây (Chat / AI cần thời gian gọi công cụ & sinh câu trả lời)
 * - `analysis`: 120 giây (Khởi chạy phân tích repository)
 */
export type RequestType = 'default' | 'chat' | 'analysis';

export const REQUEST_TIMEOUT_MS: Record<RequestType, number> = {
  default: 15_000,
  chat: 75_000,
  analysis: 120_000,
};

/**
 * Bảng mã lỗi chuẩn dùng chung giữa Backend (Vy) và Frontend (Nhi, Hoa).
 */
export const KNOWN_ERROR_CODES = new Set([
  'SESSION_EXPIRED',
  'FORBIDDEN',
  'ALREADY_ANALYZING',
  'AI_OVERLOADED',
  'AI_INVALID_RESPONSE',
  'NETWORK_OFFLINE',
  'REQUEST_TIMEOUT',
  'SERVICE_UNAVAILABLE',
  'GATEWAY_TIMEOUT',
  'VALIDATION_ERROR',
  'BAD_REQUEST',
  'NOT_FOUND',
  'ANALYSIS_JOB_FAILED',
  'JOB_FAILED',
  'INTERNAL_ERROR',
  'RATE_LIMITED',
  'GROUP21_UNAVAILABLE',
  'GROUP21_TIMEOUT',
  'GROUP21_JOB_FAILED',
  'LLM_UNAVAILABLE',
  'LLM_TIMEOUT',
  'LLM_BAD_OUTPUT',
  'VECTOR_DB_UNAVAILABLE',
  'GITHUB_UNAVAILABLE',
]);

export type KnownErrorCode =
  | 'SESSION_EXPIRED'
  | 'FORBIDDEN'
  | 'ALREADY_ANALYZING'
  | 'AI_OVERLOADED'
  | 'AI_INVALID_RESPONSE'
  | 'NETWORK_OFFLINE'
  | 'REQUEST_TIMEOUT'
  | 'SERVICE_UNAVAILABLE'
  | 'GATEWAY_TIMEOUT'
  | 'VALIDATION_ERROR'
  | 'BAD_REQUEST'
  | 'NOT_FOUND'
  | 'ANALYSIS_JOB_FAILED'
  | 'JOB_FAILED'
  | 'INTERNAL_ERROR'
  | 'RATE_LIMITED'
  | 'GROUP21_UNAVAILABLE'
  | 'GROUP21_TIMEOUT'
  | 'GROUP21_JOB_FAILED'
  | 'LLM_UNAVAILABLE'
  | 'LLM_TIMEOUT'
  | 'LLM_BAD_OUTPUT'
  | 'VECTOR_DB_UNAVAILABLE'
  | 'GITHUB_UNAVAILABLE';

export type ApiErrorKind =
  | 'network'
  | 'auth'
  | 'forbidden'
  | 'conflict'
  | 'not_found'
  | 'rate_limit'
  | 'http'
  | 'timeout'
  | 'job_failed'
  | 'aborted';

/** Nguồn gốc lỗi giúp giao diện phân biệt rõ lỗi mạng phía người dùng hay lỗi hệ thống. */
export type ErrorSource = 'user_network' | 'timeout' | 'system' | 'auth' | 'aborted';

export interface BackendErrorProgress {
  status?: string;
  stage?: string;
  progress_percent?: number | null;
  message?: string;
  elapsed_seconds?: number;
  updated_at?: string;
}

export interface BackendErrorDetails {
  project_id?: number;
  job_id?: string;
  retry_after_seconds?: number;
  progress?: BackendErrorProgress;
  [key: string]: unknown;
}

export interface BackendErrorBody {
  timestamp?: unknown;
  status?: unknown;
  code?: unknown;
  message?: unknown;
  error?: unknown;
  requestId?: unknown;
  request_id?: unknown;
  path?: unknown;
  retryAfter?: unknown;
  retry_after?: unknown;
  retry_after_seconds?: unknown;
  details?: unknown;
}

export interface ParsedBackendError {
  timestamp?: string;
  path?: string;
  code?: string;
  message: string;
  requestId?: string;
  retryAfter?: number;
  details?: BackendErrorDetails;
  isKnownCode: boolean;
}

export interface ApiErrorMetadata {
  code?: string;
  requestId?: string;
  retryAfter?: number;
  details?: BackendErrorDetails;
  timestamp?: string;
  path?: string;
  source?: ErrorSource;
  isKnownCode?: boolean;
}

/**
 * Lớp lỗi API dùng chung cho toàn Frontend (Nhi, Hoa và mọi module API).
 * Chuẩn hóa cả lỗi không có phản hồi (mất mạng / timeout) lẫn lỗi HTTP có JSON từ Backend.
 */
export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly code: string;
  readonly status?: number;
  readonly requestId?: string;
  readonly retryAfter?: number;
  /** Alias giữ tương thích ngược với code cũ. */
  readonly retryAfterSeconds?: number;
  readonly details?: BackendErrorDetails;
  readonly timestamp?: string;
  readonly path?: string;
  readonly source: ErrorSource;
  readonly isKnownCode: boolean;

  constructor(
    kind: ApiErrorKind,
    message: string,
    status?: number,
    retryAfterSeconds?: number,
    metadata: ApiErrorMetadata = {}
  ) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = status;
    this.retryAfter = metadata.retryAfter ?? retryAfterSeconds;
    this.retryAfterSeconds = this.retryAfter;
    this.requestId = metadata.requestId;
    this.details = metadata.details;
    this.timestamp = metadata.timestamp;
    this.path = metadata.path;
    this.isKnownCode = metadata.isKnownCode ?? true;
    this.code = metadata.code ?? inferDefaultCode(kind, status);
    this.source = metadata.source ?? inferDefaultSource(kind);
  }
}

function inferDefaultCode(kind: ApiErrorKind, status?: number): string {
  switch (kind) {
    case 'network':
      return 'NETWORK_OFFLINE';
    case 'timeout':
      return status === 504 ? 'GATEWAY_TIMEOUT' : 'REQUEST_TIMEOUT';
    case 'auth':
      return 'SESSION_EXPIRED';
    case 'forbidden':
      return 'FORBIDDEN';
    case 'conflict':
      return 'ALREADY_ANALYZING';
    case 'rate_limit':
      return status === 503 ? 'SERVICE_UNAVAILABLE' : 'AI_OVERLOADED';
    case 'not_found':
      return 'NOT_FOUND';
    case 'job_failed':
      return 'ANALYSIS_JOB_FAILED';
    case 'aborted':
      return 'ABORTED';
    default:
      return status ? `HTTP_${status}` : 'INTERNAL_ERROR';
  }
}

function inferDefaultSource(kind: ApiErrorKind): ErrorSource {
  switch (kind) {
    case 'network':
      return 'user_network';
    case 'timeout':
      return 'timeout';
    case 'auth':
    case 'forbidden':
      return 'auth';
    case 'aborted':
      return 'aborted';
    default:
      return 'system';
  }
}

export function parseRetryAfterSeconds(
  headerValue: string | number | null | undefined,
  fallback?: number
): number | undefined {
  if (typeof headerValue === 'number') {
    return Number.isFinite(headerValue) && headerValue > 0 ? Math.ceil(headerValue) : fallback;
  }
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

function readHeader(response: Response, headerName: string): string | null {
  try {
    return response.headers?.get?.(headerName) ?? null;
  } catch {
    return null;
  }
}

function readString(val: unknown): string | undefined {
  return typeof val === 'string' && val.trim() ? val.trim() : undefined;
}

function readPositiveNumber(val: unknown): number | undefined {
  if (typeof val === 'number' && Number.isFinite(val) && val > 0) {
    return Math.ceil(val);
  }
  if (typeof val === 'string' && /^\d+$/.test(val.trim())) {
    const n = Number.parseInt(val.trim(), 10);
    return n > 0 ? n : undefined;
  }
  return undefined;
}

function sanitizeDetailsProgress(rawProgress: unknown): BackendErrorProgress | undefined {
  if (!rawProgress || typeof rawProgress !== 'object' || Array.isArray(rawProgress)) {
    return undefined;
  }
  const p = rawProgress as Record<string, unknown>;
  const rawMessage = p.message;
  const trimmedMessage = typeof rawMessage === 'string' ? rawMessage.trim() : undefined;
  const rawPercent = p.progress_percent ?? p.progressPercent ?? p.percent;
  const progressPercent =
    typeof rawPercent === 'number' && Number.isFinite(rawPercent)
      ? Math.min(100, Math.max(0, Math.round(rawPercent)))
      : null;

  return {
    status: readString(p.status),
    stage: readString(p.stage),
    progress_percent: progressPercent,
    message: trimmedMessage,
    elapsed_seconds:
      typeof p.elapsed_seconds === 'number' && Number.isFinite(p.elapsed_seconds)
        ? Math.max(0, Math.floor(p.elapsed_seconds))
        : undefined,
    updated_at: readString(p.updated_at),
  };
}

/**
 * Đọc định dạng lỗi chung `{ timestamp, status, code, message, request_id, path, details }`
 * (hỗ trợ cả `requestId` / `retryAfter` lẫn `details.retry_after_seconds` và `details.progress`)
 * kết hợp HTTP Header `X-Request-Id` và `Retry-After`.
 */
export async function parseBackendError(response: Response): Promise<ParsedBackendError> {
  const headerRequestId = readHeader(response, 'X-Request-Id') ?? undefined;
  const headerRetryAfter = parseRetryAfterSeconds(readHeader(response, 'Retry-After'));

  let rawBody: BackendErrorBody | null = null;
  try {
    rawBody = (await response.json()) as BackendErrorBody;
  } catch {
    rawBody = null;
  }

  const rawCode = readString(rawBody?.code)?.toUpperCase();
  const isKnownCode = !rawCode || KNOWN_ERROR_CODES.has(rawCode);
  const requestId =
    readString(rawBody?.request_id) ?? readString(rawBody?.requestId) ?? headerRequestId;
  const rawDetails =
    rawBody?.details && typeof rawBody.details === 'object' && !Array.isArray(rawBody.details)
      ? ({ ...(rawBody.details as Record<string, unknown>) } as BackendErrorDetails)
      : undefined;

  if (rawDetails && rawDetails.progress !== undefined) {
    const cleanProgress = sanitizeDetailsProgress(rawDetails.progress);
    if (cleanProgress) {
      rawDetails.progress = cleanProgress;
    }
  }

  const retryAfter =
    readPositiveNumber(rawBody?.retryAfter) ??
    readPositiveNumber(rawBody?.retry_after) ??
    readPositiveNumber(rawBody?.retry_after_seconds) ??
    readPositiveNumber(rawDetails?.retry_after_seconds) ??
    readPositiveNumber(rawDetails?.retryAfter) ??
    headerRetryAfter;
  const rawMessage = readString(rawBody?.message) ?? readString(rawBody?.error) ?? '';

  return {
    timestamp: readString(rawBody?.timestamp),
    path: readString(rawBody?.path),
    code: rawCode,
    message: rawMessage,
    requestId,
    retryAfter,
    details: rawDetails,
    isKnownCode,
  };
}

export async function extractServerErrorMessage(response: Response): Promise<string> {
  const parsed = await parseBackendError(response);
  return parsed.message;
}

export interface AlreadyAnalyzingInfo {
  projectId?: string;
  jobId?: string;
  message: string;
  progress?: JobProgress;
}

/**
 * Helper dùng chung cho Hoa & Nhi để kiểm tra và trích xuất thông tin từ lỗi `409 ALREADY_ANALYZING`.
 */
export function isAlreadyAnalyzingError(err: unknown): err is ApiError {
  return err instanceof ApiError && err.code === 'ALREADY_ANALYZING';
}

export function extractAlreadyAnalyzingInfo(err: unknown): AlreadyAnalyzingInfo | null {
  if (!isAlreadyAnalyzingError(err)) {
    return null;
  }
  const rawProjectId = err.details?.project_id;
  const projectId =
    rawProjectId !== undefined && rawProjectId !== null && String(rawProjectId).trim()
      ? String(rawProjectId).trim()
      : undefined;
  const jobId = readString(err.details?.job_id);
  const progress = normalizeProgress(err.details?.progress);
  return {
    projectId,
    jobId,
    message: err.message,
    progress,
  };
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

/**
 * Tùy chọn cho `apiFetch` và `apiFetchRaw`.
 * Hoa có thể truyền `requestType` hoặc `timeoutMs`, và nhận lại `ApiError` chuẩn hóa mà không cần tự bắt lỗi riêng.
 */
export interface ApiFetchOptions extends RequestInit {
  /** Nhóm lời gọi để chọn thời gian chờ phù hợp (`default`: 15s, `chat`: 75s, `analysis`: 120s). */
  requestType?: RequestType;
  /** Ghi đè thời gian chờ (ms) nếu cần. */
  timeoutMs?: number;
  /** Không gắn header `Content-Type: application/json` (ví dụ khi gọi API text/file). */
  skipJsonContentType?: boolean;
  /** Không phát sự kiện banner 403 toàn cục khi màn hình gọi API đã tự hiển thị lỗi cục bộ. */
  suppressForbiddenBanner?: boolean;
}

function buildUnknownErrorMessage(requestId?: string): string {
  return requestId
    ? `Đã xảy ra lỗi không xác định từ hệ thống (Mã tra cứu: ${requestId}). Vui lòng thử lại hoặc báo quản trị viên.`
    : 'Đã xảy ra lỗi không xác định từ hệ thống. Vui lòng thử lại sau.';
}

export function handleHttpFailure(
  status: number,
  statusText: string,
  path: string,
  serverMsg: string,
  retryAfterHeader?: string | null,
  suppressForbiddenBanner = false,
  parsed?: ParsedBackendError
): never {
  const code = parsed?.code;
  const requestId = parsed?.requestId;
  const retryAfter = parsed?.retryAfter ?? parseRetryAfterSeconds(retryAfterHeader);
  const details = parsed?.details;
  const timestamp = parsed?.timestamp;
  const errPath = parsed?.path ?? path;

  if (status === 401 || code === 'SESSION_EXPIRED') {
    if (path.includes('/auth/login')) {
      throw new ApiError(
        'auth',
        serverMsg || 'Email, tên đăng nhập hoặc mật khẩu không chính xác.',
        401,
        undefined,
        { code: code || 'INVALID_CREDENTIALS', requestId, details, timestamp, path: errPath, source: 'auth' }
      );
    }
    if (path.includes('/auth/register')) {
      throw new ApiError('auth', serverMsg || 'Không thể đăng ký tài khoản.', 401, undefined, {
        code: code || 'REGISTER_UNAUTHORIZED',
        requestId,
        details,
        timestamp,
        path: errPath,
        source: 'auth',
      });
    }
    const expiredMessage =
      serverMsg || 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để tiếp tục.';
    notifyUnauthorized(undefined, expiredMessage);
    throw new ApiError('auth', expiredMessage, 401, undefined, {
      code: 'SESSION_EXPIRED',
      requestId,
      details,
      timestamp,
      path: errPath,
      source: 'auth',
    });
  }

  if (status === 403 || code === 'FORBIDDEN') {
    const msg = FORBIDDEN_MESSAGE;
    if (!suppressForbiddenBanner) {
      notifyForbidden(serverMsg || msg, path);
    }
    throw new ApiError('forbidden', msg, 403, undefined, {
      code: 'FORBIDDEN',
      requestId,
      details,
      timestamp,
      path: errPath,
      source: 'auth',
    });
  }

  if (code === 'ALREADY_ANALYZING' || (status === 409 && path.includes('analyze'))) {
    throw new ApiError(
      'conflict',
      serverMsg || 'Dự án này đang được phân tích. Đang chuyển tới trang theo dõi tiến trình.',
      409,
      retryAfter,
      {
        code: 'ALREADY_ANALYZING',
        requestId,
        retryAfter,
        details,
        timestamp,
        path: errPath,
        source: 'system',
      }
    );
  }

  if (code === 'AI_OVERLOADED' || code === 'RATE_LIMITED' || status === 429) {
    const waitSeconds = retryAfter ?? 30;
    throw new ApiError(
      'rate_limit',
      serverMsg || `Hệ thống đang quá tải, vui lòng thử lại sau ${waitSeconds} giây.`,
      status,
      waitSeconds,
      {
        code: code || 'AI_OVERLOADED',
        requestId,
        retryAfter: waitSeconds,
        details,
        timestamp,
        path: errPath,
        source: 'system',
      }
    );
  }

  if (
    code === 'SERVICE_UNAVAILABLE' ||
    code === 'GROUP21_UNAVAILABLE' ||
    code === 'LLM_UNAVAILABLE' ||
    code === 'VECTOR_DB_UNAVAILABLE' ||
    status === 503
  ) {
    const waitSeconds = retryAfter ?? 30;
    throw new ApiError(
      'rate_limit',
      serverMsg || `Dịch vụ tạm thời gián đoạn hoặc quá tải, vui lòng thử lại sau ${waitSeconds} giây.`,
      503,
      waitSeconds,
      {
        code: code || 'SERVICE_UNAVAILABLE',
        requestId,
        retryAfter: waitSeconds,
        details,
        timestamp,
        path: errPath,
        source: 'system',
      }
    );
  }

  if (code === 'GATEWAY_TIMEOUT' || code === 'GROUP21_TIMEOUT' || code === 'LLM_TIMEOUT' || status === 504) {
    throw new ApiError(
      'timeout',
      serverMsg || 'Máy chủ xử lý vượt quá thời gian chờ (504). Vui lòng thử lại.',
      504,
      undefined,
      {
        code: code || 'GATEWAY_TIMEOUT',
        requestId,
        details,
        timestamp,
        path: errPath,
        source: 'system',
      }
    );
  }

  if (code === 'REQUEST_TIMEOUT' || status === 408) {
    throw new ApiError(
      'timeout',
      serverMsg || 'Yêu cầu vượt quá thời gian chờ. Vui lòng thử lại.',
      status,
      undefined,
      {
        code: 'REQUEST_TIMEOUT',
        requestId,
        details,
        timestamp,
        path: errPath,
        source: 'timeout',
      }
    );
  }

  if (code === 'AI_INVALID_RESPONSE' || code === 'LLM_BAD_OUTPUT') {
    throw new ApiError(
      'http',
      serverMsg || 'AI trả về phản hồi không đúng định dạng. Vui lòng bấm Gửi lại.',
      status,
      undefined,
      {
        code: code || 'AI_INVALID_RESPONSE',
        requestId,
        details,
        timestamp,
        path: errPath,
        source: 'system',
      }
    );
  }

  if (code === 'GROUP21_JOB_FAILED' || code === 'ANALYSIS_JOB_FAILED' || code === 'JOB_FAILED') {
    throw new ApiError(
      'job_failed',
      serverMsg || 'Phân tích repository thất bại. Vui lòng thử lại.',
      status,
      undefined,
      {
        code,
        requestId,
        details,
        timestamp,
        path: errPath,
        source: 'system',
      }
    );
  }

  if (status === 404 || code === 'NOT_FOUND') {
    const msg =
      path.includes('analyze') || path.includes('/jobs/')
        ? 'Không tìm thấy endpoint phân tích.'
        : serverMsg || `Không tìm thấy dữ liệu tại ${path} (HTTP 404).`;
    throw new ApiError('not_found', msg, 404, undefined, {
      code: 'NOT_FOUND',
      requestId,
      details,
      timestamp,
      path: errPath,
      source: 'system',
    });
  }

  if (parsed && !parsed.isKnownCode) {
    throw new ApiError('http', buildUnknownErrorMessage(requestId), status, undefined, {
      code: code || `HTTP_${status}`,
      requestId,
      details,
      timestamp,
      path: errPath,
      source: 'system',
      isKnownCode: false,
    });
  }

  const baseMessage = serverMsg || `Máy chủ phản hồi lỗi ${status} ${statusText}`.trim();
  const formattedMessage =
    status >= 500 && requestId && !baseMessage.includes(requestId)
      ? `${baseMessage} (Mã tra cứu: ${requestId})`
      : baseMessage;

  throw new ApiError('http', formattedMessage, status, retryAfter, {
    code: code || `HTTP_${status}`,
    requestId,
    retryAfter,
    details,
    timestamp,
    path: errPath,
    source: 'system',
    isKnownCode: true,
  });
}

/**
 * Thực thi `fetch` qua lớp dùng chung:
 * - Tự gắn JWT Bearer token
 * - Quản lý timeout theo `requestType` bằng `AbortController`
 * - Phát hiện mất mạng kết hợp `online`/`offline` và kết quả gọi thực tế
 * - Chuẩn hóa mọi lỗi thành `ApiError`
 */
async function executeRequest(path: string, options: ApiFetchOptions = {}): Promise<Response> {
  const {
    requestType = 'default',
    timeoutMs,
    skipJsonContentType = false,
    suppressForbiddenBanner = false,
    signal: externalSignal,
    ...fetchOptions
  } = options;

  const isPublicAuth = path.includes('/auth/login') || path.includes('/auth/register');
  const headers = buildAuthHeaders(fetchOptions.headers, !skipJsonContentType);
  if (isPublicAuth) {
    headers.delete('Authorization');
  }

  const effectiveTimeoutMs = timeoutMs ?? REQUEST_TIMEOUT_MS[requestType];
  const controller = new AbortController();
  let timedOut = false;

  const timeoutId =
    effectiveTimeoutMs > 0
      ? globalThis.setTimeout(() => {
          timedOut = true;
          controller.abort();
        }, effectiveTimeoutMs)
      : undefined;

  const onExternalAbort = () => controller.abort();
  if (externalSignal) {
    if (externalSignal.aborted) {
      if (timeoutId !== undefined) {
        globalThis.clearTimeout(timeoutId);
      }
      throw new ApiError('aborted', 'Đã hủy yêu cầu.', undefined, undefined, {
        code: 'ABORTED',
        source: 'aborted',
      });
    }
    externalSignal.addEventListener('abort', onExternalAbort, { once: true });
  }

  let response: Response;
  try {
    response = await fetch(`${BASE_URL}${path}`, {
      ...fetchOptions,
      headers,
      signal: controller.signal,
    });
  } catch (err) {
    if (timedOut) {
      throw new ApiError(
        'timeout',
        requestType === 'chat'
          ? `Yêu cầu hỏi đáp vượt quá thời gian chờ (${Math.round(effectiveTimeoutMs / 1000)} giây). Vui lòng bấm Gửi lại.`
          : `Yêu cầu vượt quá thời gian chờ (${Math.round(effectiveTimeoutMs / 1000)} giây). Vui lòng thử lại.`,
        undefined,
        undefined,
        { code: 'REQUEST_TIMEOUT', source: 'timeout' }
      );
    }
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('aborted', 'Đã hủy yêu cầu.', undefined, undefined, {
        code: 'ABORTED',
        source: 'aborted',
      });
    }
    reportNetworkFailure();
    throw new ApiError(
      'network',
      'Mất kết nối mạng hoặc không thể kết nối tới máy chủ. Vui lòng kiểm tra đường truyền của bạn.',
      undefined,
      undefined,
      { code: 'NETWORK_OFFLINE', source: 'user_network' }
    );
  } finally {
    if (timeoutId !== undefined) {
      globalThis.clearTimeout(timeoutId);
    }
    externalSignal?.removeEventListener('abort', onExternalAbort);
  }

  // Bất kỳ phản hồi HTTP nào từ server đều xác nhận mạng vẫn thông
  reportApiReachable();

  if (!response.ok) {
    const parsed = await parseBackendError(response);
    handleHttpFailure(
      response.status,
      response.statusText,
      path,
      parsed.message,
      readHeader(response, 'Retry-After'),
      suppressForbiddenBanner,
      parsed
    );
  }

  return response;
}

/**
 * Hàm gọi API trả JSON dùng chung cho toàn Frontend (Nhi & Hoa dùng chung).
 * Tự động gắn token, áp dụng timeout theo `requestType`, xử lý `401/403/409/429/503/504` và offline.
 */
export async function apiFetch<T>(path: string, options: ApiFetchOptions = {}): Promise<T> {
  const response = await executeRequest(path, options);

  if (response.status === 204) {
    return undefined as T;
  }

  if (typeof response.text === 'function') {
    const text = await response.text();
    if (!text.trim()) {
      return undefined as T;
    }
    try {
      return JSON.parse(text) as T;
    } catch {
      const requestId = readHeader(response, 'X-Request-Id') ?? undefined;
      if (options.requestType === 'chat' || path.includes('/chat')) {
        throw new ApiError(
          'http',
          'AI trả về phản hồi không đúng định dạng JSON. Vui lòng bấm Gửi lại.',
          response.status,
          undefined,
          { code: 'AI_INVALID_RESPONSE', requestId, source: 'system' }
        );
      }
      throw new ApiError(
        'http',
        buildUnknownErrorMessage(requestId),
        response.status,
        undefined,
        { code: 'INVALID_JSON', requestId, source: 'system', isKnownCode: false }
      );
    }
  }

  return (await response.json()) as T;
}

/**
 * Phiên bản trả nguyên `Response` (dùng cho endpoint có thể trả text/plain hoặc JSON như `/api/files`),
 * vẫn hưởng đầy đủ cơ chế timeout, offline detection và chuẩn hóa lỗi của `apiFetch`.
 */
export async function apiFetchRaw(path: string, options: ApiFetchOptions = {}): Promise<Response> {
  return executeRequest(path, options);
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
  return apiFetch<JobResponse & { project_id?: number }>('/api/projects/analyze', {
    method: 'POST',
    requestType: 'analysis',
    body: JSON.stringify({ repo_url: repoUrl, branch }),
    signal,
  });
}

/**
 * GET /api/projects/jobs/:id: hỏi trạng thái job qua Backend Spring Boot Nhóm 2.2.
 */
export function fetchJob(jobId: string, signal?: AbortSignal): Promise<JobResponse> {
  return apiFetch<JobResponse>(`/api/projects/jobs/${encodeURIComponent(jobId)}`, {
    requestType: 'default',
    signal,
  });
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
  errorCode?: string;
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
    name:
      typeof (raw.display_name ?? raw.displayName ?? raw.name) === 'string'
        ? String(raw.display_name ?? raw.displayName ?? raw.name)
        : undefined,
    repoUrl:
      typeof (raw.repo_url ?? raw.repoUrl) === 'string'
        ? String(raw.repo_url ?? raw.repoUrl)
        : undefined,
    branch: typeof raw.branch === 'string' ? raw.branch : undefined,
    commitSha:
      typeof (raw.commit_sha ?? raw.commitSha ?? raw.latest_commit_sha ?? raw.latestCommitSha) ===
      'string'
        ? String(
            raw.commit_sha ?? raw.commitSha ?? raw.latest_commit_sha ?? raw.latestCommitSha
          )
        : undefined,
    status: String(raw.status ?? 'processing'),
    jobId:
      typeof (raw.job_id ?? raw.jobId ?? raw.last_job_id ?? raw.lastJobId) === 'string'
        ? String(raw.job_id ?? raw.jobId ?? raw.last_job_id ?? raw.lastJobId)
        : undefined,
    progress: normalizeProgress(raw.progress ?? raw),
    errorCode:
      typeof (raw.error_code ?? raw.errorCode) === 'string'
        ? String(raw.error_code ?? raw.errorCode)
        : undefined,
    errorMessage,
  };
}

/**
 * GET /api/projects/:id/analysis: lấy trạng thái phân tích hiện tại của dự án.
 * Tự động fallback sang /status hoặc GET /api/projects nếu backend cũ trả 404.
 */
export async function fetchProjectStatus(
  projectId: string,
  signal?: AbortSignal,
  jobId?: string
): Promise<ProjectStatusResponse> {
  const encodedId = encodeURIComponent(projectId);
  const query = jobId ? `?job_id=${encodeURIComponent(jobId)}` : '';
  try {
    const raw = await apiFetch<Record<string, unknown>>(
      `/api/projects/${encodedId}/analysis${query}`,
      { requestType: 'default', signal }
    );
    return mapProjectStatusPayload(projectId, raw ?? {});
  } catch (err) {
    if (err instanceof ApiError && err.kind === 'not_found') {
      try {
        const legacy = await apiFetch<Record<string, unknown>>(
          `/api/projects/${encodedId}/status`,
          { requestType: 'default', signal }
        );
        return mapProjectStatusPayload(projectId, legacy ?? {});
      } catch (innerErr) {
        if (!(innerErr instanceof ApiError && innerErr.kind === 'not_found')) {
          throw innerErr;
        }
      }

      const list = await apiFetch<unknown>('/api/projects', { requestType: 'default', signal });
      const rows = Array.isArray(list) ? list : [];
      const matched = rows.find(
        (item): item is Record<string, unknown> =>
          Boolean(item && typeof item === 'object') &&
          String(
            (item as Record<string, unknown>).id ??
              (item as Record<string, unknown>).project_id ??
              ''
          ) === String(projectId)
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
    const data = await apiFetch<LoginApiResponse>('/api/auth/login', {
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
    await apiFetch<LoginApiResponse>('/api/auth/register', {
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
 * Chuyển lỗi bất kỳ thành thông báo tiếng Việt chuẩn dùng chung cho Nhi & Hoa:
 * phân biệt rõ lỗi mạng người dùng vs lỗi hệ thống, giữ requestId và retryAfterSeconds.
 */
export function describeError(err: unknown): {
  title: string;
  detail: string;
  source?: ErrorSource;
  code?: string;
  requestId?: string;
  retryAfterSeconds?: number;
} {
  if (err instanceof ApiError) {
    const requestSuffix = err.requestId ? ` (Mã tra cứu: ${err.requestId})` : '';
    switch (err.kind) {
      case 'network':
        return {
          title: 'Bạn đang offline hoặc mất kết nối mạng',
          detail:
            'Không thể kết nối tới máy chủ do lỗi mạng phía bạn. Kiểm tra kết nối internet rồi bấm Thử lại.',
          source: 'user_network',
          code: err.code,
        };
      case 'rate_limit': {
        const seconds = err.retryAfterSeconds ?? 30;
        return {
          title: 'Dịch vụ đang quá tải hoặc tạm gián đoạn',
          detail: `Hệ thống đang bận, vui lòng thử lại sau ${seconds} giây.${requestSuffix}`,
          source: 'system',
          code: err.code,
          requestId: err.requestId,
          retryAfterSeconds: seconds,
        };
      }
      case 'forbidden':
        return {
          title: 'Từ chối quyền truy cập (HTTP 403)',
          detail: err.message || FORBIDDEN_MESSAGE,
          source: 'auth',
          code: err.code,
          requestId: err.requestId,
        };
      case 'auth':
        return {
          title: 'Phiên đăng nhập không hợp lệ hoặc đã hết hạn',
          detail: err.message || 'Vui lòng đăng nhập lại.',
          source: 'auth',
          code: err.code,
          requestId: err.requestId,
        };
      case 'conflict':
        return {
          title: 'Dự án đang được phân tích',
          detail: err.message,
          source: 'system',
          code: err.code,
          requestId: err.requestId,
        };
      case 'not_found':
        return {
          title: 'Không tìm thấy endpoint hoặc dữ liệu',
          detail: err.message || 'Kiểm tra VITE_API_URL trỏ tới Backend (mặc định http://localhost:8080).',
          source: 'system',
          code: err.code,
          requestId: err.requestId,
        };
      case 'timeout':
        return {
          title:
            err.code === 'GATEWAY_TIMEOUT' || err.code === 'GROUP21_TIMEOUT' || err.code === 'LLM_TIMEOUT'
              ? 'Máy chủ xử lý quá hạn (504)'
              : 'Yêu cầu vượt quá thời gian chờ',
          detail: `${err.message}${requestSuffix}`,
          source: err.source,
          code: err.code,
          requestId: err.requestId,
        };
      case 'job_failed':
        return {
          title: 'Phân tích repository thất bại',
          detail: `${err.message || 'Kiểm tra link có công khai không, rồi bấm Thử lại.'}${requestSuffix}`,
          source: 'system',
          code: err.code,
          requestId: err.requestId,
        };
      case 'aborted':
        return {
          title: 'Đã hủy thao tác',
          detail: 'Bấm Thử lại nếu bạn muốn thực hiện lại.',
          source: 'aborted',
          code: err.code,
        };
      default:
        return {
          title: 'Máy chủ trả về lỗi',
          detail: err.isKnownCode ? `${err.message}${requestSuffix}` : buildUnknownErrorMessage(err.requestId),
          source: 'system',
          code: err.code,
          requestId: err.requestId,
        };
    }
  }
  return {
    title: 'Thao tác chưa hoàn tất',
    detail: 'Đã xảy ra lỗi ngoài ý muốn. Vui lòng thử lại.',
    source: 'system',
  };
}
