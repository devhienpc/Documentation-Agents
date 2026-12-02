import { afterEach, describe, expect, it, vi } from 'vitest';
import { openCode, registerOpenCodeHandler } from './openCode';
import { buildStaticAssistantReply } from '../data/staticDemoData';

describe('openCode', () => {
  afterEach(() => {
    registerOpenCodeHandler(null);
  });

  it('invokes registered handler with file_path, start_line, end_line', async () => {
    const handler = vi.fn();
    registerOpenCodeHandler(handler);

    await openCode('server/routes/auth.js', 9, 28);

    expect(handler).toHaveBeenCalledTimes(1);
    expect(handler).toHaveBeenCalledWith('server/routes/auth.js', 9, 28, undefined);
  });

  it('defaults end_line to start_line when omitted', async () => {
    const handler = vi.fn();
    registerOpenCodeHandler(handler);

    await openCode('server/utils/jwt.js', 12);

    expect(handler).toHaveBeenCalledWith('server/utils/jwt.js', 12, 12, undefined);
  });

  it('ignores empty file_path', async () => {
    const handler = vi.fn();
    registerOpenCodeHandler(handler);

    await openCode('   ', 1, 5);

    expect(handler).not.toHaveBeenCalled();
  });
});

describe('buildStaticAssistantReply', () => {
  it('returns cited answer for matching login/auth questions', () => {
    const reply = buildStaticAssistantReply('Luồng đăng nhập hoạt động như thế nào?');
    expect(reply.notFound).toBeUndefined();
    expect(reply.citations?.length).toBeGreaterThan(0);
    expect(reply.citations?.[0]).toEqual({
      filePath: 'server/routes/auth.js',
      startLine: 9,
      endLine: 28,
    });
  });

  it('returns notFound state for unmatched questions without fake citations', () => {
    const reply = buildStaticAssistantReply('Thanh toán VNPay được xử lý ở đâu?');
    expect(reply.notFound).toBe(true);
    expect(reply.citations).toBeUndefined();
  });
});
