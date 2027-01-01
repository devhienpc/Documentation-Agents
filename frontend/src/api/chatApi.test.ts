import { afterEach, describe, expect, it, vi } from 'vitest';
import { NOT_FOUND_CHAT_MESSAGE, sendChatMessage } from './chatApi';
import { ApiError } from './client';

describe('sendChatMessage', () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it('normalizes valid citations and filters malformed ones when found = true', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        json: async () => ({
          found: true,
          answer: 'Xem `loginHandler` [server/routes/auth.js:9-28].',
          citations: [
            { file_path: 'server/routes/auth.js', start_line: 9, end_line: 28 },
            { file_path: 'server/routes/auth.js', start_line: 9, end_line: 28 },
            { file_path: '', start_line: 1, end_line: 5 },
            { file_path: 'broken.js', start_line: 0, end_line: 0 },
            { file_path: 'reversed.js', start_line: 30, end_line: 10 },
          ],
        }),
      })
    );

    const res = await sendChatMessage({ projectId: '1', question: 'Đăng nhập?' });
    expect(res).toEqual({
      found: true,
      answer: 'Xem `loginHandler` [server/routes/auth.js:9-28].',
      citations: [{ filePath: 'server/routes/auth.js', startLine: 9, endLine: 28 }],
    });
  });

  it('returns standard not-found message and empty citations when found = false', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        json: async () => ({
          found: false,
          answer: 'Không có dữ liệu',
          citations: [{ file_path: 'ignored.js', start_line: 1, end_line: 2 }],
        }),
      })
    );

    const res = await sendChatMessage({ projectId: '1', question: 'VNPay ở đâu?' });
    expect(res).toEqual({
      found: false,
      answer: NOT_FOUND_CHAT_MESSAGE,
      citations: [],
    });
  });

  it('throws friendly ApiError on HTTP error or network failure', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 500,
        json: async () => ({ message: 'Lỗi xử lý LLM trên server' }),
      })
    );

    await expect(sendChatMessage({ projectId: '1', question: 'Test' })).rejects.toThrowError(
      ApiError
    );

    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    await expect(sendChatMessage({ projectId: '1', question: 'Test' })).rejects.toMatchObject({
      kind: 'network',
    });
  });

  it('preserves unverified citation flag, warning, and toolCallsCount in Chat v2 response', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        json: async () => ({
          found: true,
          answer: 'Xem `loginHandler` [server/routes/auth.js:9-28].',
          warning: 'Cảnh báo: trích dẫn chưa xác minh',
          unverifiedCitationsRemoved: 1,
          toolCallsCount: 3,
          citations: [
            { file_path: 'server/routes/auth.js', start_line: 9, end_line: 28, verified: false },
          ],
        }),
      })
    );

    const res = await sendChatMessage({ projectId: '1', question: 'Đăng nhập?' });
    expect(res).toEqual({
      found: true,
      answer: 'Xem `loginHandler` [server/routes/auth.js:9-28].',
      warning: 'Cảnh báo: trích dẫn chưa xác minh',
      unverifiedCitationsRemoved: 1,
      toolCallsCount: 3,
      citations: [
        { filePath: 'server/routes/auth.js', startLine: 9, endLine: 28, verified: false },
      ],
    });
  });

  it('preserves token usage from the chat response', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        json: async () => ({
          found: true,
          answer: 'Đã tra cứu [server/routes/auth.js:9-28].',
          citations: [{ file_path: 'server/routes/auth.js', start_line: 9, end_line: 28 }],
          tokensUsed: 42,
        }),
      })
    );

    const res = await sendChatMessage({ projectId: '1', question: 'Đăng nhập?' });
    expect(res.tokensUsed).toBe(42);
  });

  it('throws forbidden ApiError on HTTP 403 response', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: false,
        status: 403,
        json: async () => ({ message: 'Bạn không có quyền sử dụng chức năng này' }),
      })
    );

    await expect(sendChatMessage({ projectId: '1', question: 'Test' })).rejects.toMatchObject({
      kind: 'forbidden',
      status: 403,
    });
  });

  it('throws AI_INVALID_RESPONSE when chat returns malformed payload', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue({
        ok: true,
        status: 200,
        headers: { get: () => null },
        text: async () => 'not-valid-json{',
      })
    );

    await expect(sendChatMessage({ projectId: '1', question: 'Test' })).rejects.toMatchObject({
      kind: 'http',
      code: 'AI_INVALID_RESPONSE',
      source: 'system',
    });
  });
});
