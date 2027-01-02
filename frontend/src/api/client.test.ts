import { afterEach, describe, expect, it, vi } from 'vitest';
import {
  ApiError,
  apiFetch,
  extractAlreadyAnalyzingInfo,
  fetchProjectStatus,
  REQUEST_TIMEOUT_MS,
} from './client';
import {
  formatActiveStageMessage,
  formatAnalysisStage,
  normalizeProgress,
} from '../utils/analysisProgress';
import { mapChatError } from '../context/ChatSessionContext';
import {
  isCurrentlyOffline,
  resetNetworkStatusForTests,
} from '../utils/networkStatus';

function makeResponse(
  status: number,
  body: unknown,
  headers: Record<string, string> = {},
  ok = status >= 200 && status < 300
): Response {
  const headerMap = new Map<string, string>();
  Object.entries(headers).forEach(([k, v]) => headerMap.set(k.toLowerCase(), v));
  const textBody = typeof body === 'string' ? body : JSON.stringify(body);
  return {
    ok,
    status,
    statusText: String(status),
    headers: {
      get: (name: string) => headerMap.get(name.toLowerCase()) ?? null,
    },
    text: async () => textBody,
    json: async () => (typeof body === 'string' ? JSON.parse(body) : body),
  } as unknown as Response;
}

describe('shared apiFetch error & network contract', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
    resetNetworkStatusForTests(true);
  });

  it('configures longer timeout for chat than default API calls', () => {
    expect(REQUEST_TIMEOUT_MS.default).toBe(15_000);
    expect(REQUEST_TIMEOUT_MS.chat).toBeGreaterThanOrEqual(60_000);
    expect(REQUEST_TIMEOUT_MS.chat).toBeLessThanOrEqual(90_000);
  });

  it('parses standard backend JSON error with X-Request-Id and Retry-After headers', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        makeResponse(
          429,
          {
            code: 'AI_OVERLOADED',
            message: 'AI đang quá tải, thử lại sau 20 giây.',
            details: { queueDepth: 12 },
          },
          { 'X-Request-Id': 'req-429-abc', 'Retry-After': '20' }
        )
      )
    );

    await expect(apiFetch('/api/chat', { method: 'POST', requestType: 'chat' })).rejects.toMatchObject({
      name: 'ApiError',
      kind: 'rate_limit',
      code: 'AI_OVERLOADED',
      status: 429,
      requestId: 'req-429-abc',
      retryAfter: 20,
      retryAfterSeconds: 20,
      details: { queueDepth: 12 },
      source: 'system',
    });
  });

  it('shows friendly generic message with requestId when backend sends unknown error code', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        makeResponse(500, {
          code: 'WEIRD_INTERNAL_XYZ',
          message: 'NullPointerException in FooService.java:42',
          requestId: 'req-xyz-999',
        })
      )
    );

    try {
      await apiFetch('/api/projects');
      expect.fail('Expected apiFetch to throw ApiError');
    } catch (err) {
      expect(err).toBeInstanceOf(ApiError);
      const apiErr = err as ApiError;
      expect(apiErr.isKnownCode).toBe(false);
      expect(apiErr.requestId).toBe('req-xyz-999');
      expect(apiErr.message).toContain('req-xyz-999');
      expect(apiErr.message).not.toContain('NullPointerException');
    }
  });

  it('handles ALREADY_ANALYZING (409) with details.project_id, details.progress, request_id, timestamp, and path', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        makeResponse(409, {
          timestamp: '2026-12-31T01:55:00Z',
          status: 409,
          code: 'ALREADY_ANALYZING',
          message: 'Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.',
          request_id: 'req-8f3c2a1b',
          path: '/api/projects/analyze',
          details: {
            project_id: 12,
            job_id: 'job-mock-001',
            progress: {
              status: 'processing',
              stage: 'indexing',
              progress_percent: 96,
              message: '\tĐang lập chỉ mục',
              elapsed_seconds: 42,
              updated_at: '2026-12-31T01:54:58Z',
            },
          },
        })
      )
    );

    await expect(apiFetch('/api/projects/analyze', { method: 'POST' })).rejects.toMatchObject({
      kind: 'conflict',
      code: 'ALREADY_ANALYZING',
      status: 409,
      requestId: 'req-8f3c2a1b',
      timestamp: '2026-12-31T01:55:00Z',
      path: '/api/projects/analyze',
      details: {
        project_id: 12,
        job_id: 'job-mock-001',
        progress: {
          status: 'processing',
          stage: 'indexing',
          progress_percent: 96,
          message: 'Đang lập chỉ mục',
          elapsed_seconds: 42,
          updated_at: '2026-12-31T01:54:58Z',
        },
      },
    });
  });

  it('extracts trimmed initial progress via extractAlreadyAnalyzingInfo and fetches GET /api/projects/{id}/analysis', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        makeResponse(409, {
          timestamp: '2026-12-31T01:55:00Z',
          status: 409,
          code: 'ALREADY_ANALYZING',
          message: 'Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.',
          request_id: 'req-8f3c2a1b',
          path: '/api/projects/analyze',
          details: {
            project_id: 12,
            job_id: 'job-mock-001',
            progress: {
              status: 'processing',
              stage: 'indexing',
              progress_percent: 96,
              message: '\tĐang lập chỉ mục  ',
              elapsed_seconds: 42,
              updated_at: '2026-12-31T01:54:58Z',
            },
          },
        })
      )
    );

    try {
      await apiFetch('/api/projects/analyze', { method: 'POST' });
      expect.fail('Expected 409 ApiError');
    } catch (err) {
      const info = extractAlreadyAnalyzingInfo(err);
      expect(info).toEqual({
        projectId: '12',
        jobId: 'job-mock-001',
        message: 'Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.',
        progress: {
          status: 'processing',
          stage: 'indexing',
          percent: 96,
          progress_percent: 96,
          message: 'Đang lập chỉ mục',
          elapsed_seconds: 42,
          updated_at: '2026-12-31T01:54:58Z',
        },
      });
    }

    const fetchMock = vi.fn().mockResolvedValue(
      makeResponse(200, {
        project_id: 12,
        job_id: 'job-mock-001',
        status: 'processing',
        stage: 'parsing',
        progress_percent: 35,
        message: '\tĐang phân tích AST ',
        elapsed_seconds: 18,
        updated_at: '2026-12-31T01:55:10Z',
      })
    );
    vi.stubGlobal('fetch', fetchMock);

    const statusRes = await fetchProjectStatus('12');
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining('/api/projects/12/analysis'),
      expect.any(Object)
    );
    expect(statusRes.progress).toMatchObject({
      stage: 'parsing',
      progress_percent: 35,
      message: 'Đang phân tích AST',
      elapsed_seconds: 18,
    });

    expect(formatAnalysisStage('indexing')).toBe('Lập chỉ mục');
    expect(formatActiveStageMessage('generating_docs')).toBe('Đang sinh tài liệu...');
    expect(normalizeProgress({ stage: 'parsing', message: '   ' })?.message).toBeUndefined();
  });

  it('distinguishes NETWORK_OFFLINE from REQUEST_TIMEOUT and clears offline when API responds', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));

    await expect(apiFetch('/api/library')).rejects.toMatchObject({
      kind: 'network',
      code: 'NETWORK_OFFLINE',
      source: 'user_network',
    });
    expect(isCurrentlyOffline()).toBe(true);

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(makeResponse(200, [])));
    await expect(apiFetch('/api/library')).resolves.toEqual([]);
    expect(isCurrentlyOffline()).toBe(false);
  });

  it('aborts with REQUEST_TIMEOUT when exceeding timeoutMs without marking offline', async () => {
    vi.useFakeTimers();
    vi.stubGlobal(
      'fetch',
      vi.fn((_url: string, init?: RequestInit) => {
        return new Promise((_resolve, reject) => {
          init?.signal?.addEventListener('abort', () => {
            reject(new DOMException('The operation was aborted.', 'AbortError'));
          });
        });
      })
    );

    const pending = apiFetch('/api/library', { timeoutMs: 200 });
    const assertion = expect(pending).rejects.toMatchObject({
      kind: 'timeout',
      code: 'REQUEST_TIMEOUT',
      source: 'timeout',
    });
    await vi.advanceTimersByTimeAsync(250);
    await assertion;
    expect(isCurrentlyOffline()).toBe(false);
  });

  it('handles 504 GATEWAY_TIMEOUT and SESSION_EXPIRED cleanly', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        makeResponse(504, {
          code: 'GATEWAY_TIMEOUT',
          message: 'Dịch vụ AI phản hồi quá hạn.',
          requestId: 'req-504',
        })
      )
    );

    await expect(apiFetch('/api/chat', { method: 'POST', requestType: 'chat' })).rejects.toMatchObject({
      kind: 'timeout',
      code: 'GATEWAY_TIMEOUT',
      status: 504,
      source: 'system',
    });

    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        makeResponse(401, {
          code: 'SESSION_EXPIRED',
          message: 'Phiên đăng nhập đã hết hạn.',
        })
      )
    );

    await expect(apiFetch('/api/library')).rejects.toMatchObject({
      kind: 'auth',
      code: 'SESSION_EXPIRED',
      status: 401,
      source: 'auth',
    });
  });
});

describe('mapChatError', () => {
  it('distinguishes user network errors from AI system and permission errors', () => {
    const netErr = mapChatError(
      new ApiError('network', 'Mất mạng', undefined, undefined, {
        code: 'NETWORK_OFFLINE',
        source: 'user_network',
      })
    );
    expect(netErr.sourceType).toBe('user_network');
    expect(netErr.code).toBe('NETWORK_OFFLINE');

    const overloadedErr = mapChatError(
      new ApiError('rate_limit', 'Quá tải', 429, 15, {
        code: 'AI_OVERLOADED',
        source: 'system',
      })
    );
    expect(overloadedErr.sourceType).toBe('system');
    expect(overloadedErr.retryAfterSeconds).toBe(15);
    expect(overloadedErr.message).toContain('15');

    const invalidErr = mapChatError(
      new ApiError('http', 'AI trả sai định dạng', 502, undefined, {
        code: 'AI_INVALID_RESPONSE',
        source: 'system',
      })
    );
    expect(invalidErr.sourceType).toBe('system');
    expect(invalidErr.code).toBe('AI_INVALID_RESPONSE');

    const forbiddenErr = mapChatError(
      new ApiError('forbidden', 'Bạn không có quyền sử dụng chức năng này', 403, undefined, {
        code: 'FORBIDDEN',
        source: 'auth',
      })
    );
    expect(forbiddenErr.sourceType).toBe('auth');
    expect(forbiddenErr.code).toBe('FORBIDDEN');
  });
});
