import type { JobResultData } from '../types/docs';

const ENV_API_URL: string | undefined = import.meta.env.VITE_API_URL;
const ENV_API_KEY: string | undefined = import.meta.env.VITE_API_KEY;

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
  let response: Response;
  try {
    response = await fetch(`${base}${path}`, {
      ...options,
      headers: {
        'Content-Type': 'application/json',
        ...options.headers,
      },
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('aborted', 'Đã hủy yêu cầu.');
    }
    throw new ApiError('network', 'Không kết nối được tới máy chủ phân tích.');
  }

  if (!response.ok) {
    if (response.status === 401 || response.status === 403) {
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
