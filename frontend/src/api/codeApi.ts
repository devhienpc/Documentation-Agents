import { buildAuthHeaders, FORBIDDEN_MESSAGE } from './client';
import { notifyForbidden } from '../utils/authStorage';

const BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:8080';
const CODE_ENDPOINT = import.meta.env.VITE_CODE_ENDPOINT || '/api/files';

export interface FetchCodeParams {
  filePath: string;
  startLine?: number;
  endLine?: number;
  projectId?: string;
  signal?: AbortSignal;
}

export interface CodeSnippetResult {
  filePath: string;
  code: string;
  startLine: number;
  endLine: number;
  baseLine: number;
  source: 'api' | 'mock';
  fallbackReason?: string;
}

/**
 * Dữ liệu mã nguồn mẫu khớp với mock-2.1/result_1.json
 * dùng làm fallback khi endpoint backend của Phúc chưa sẵn sàng.
 */
const MOCK_SOURCE_FILES: Record<string, string> = {
  'server/routes/auth.js': [
    "const express = require('express');",
    "const { verifyPassword } = require('../services/authService');",
    "const { signAccessToken } = require('../utils/jwt');",
    '',
    'const router = express.Router();',
    '',
    '/**',
    ' * POST /api/auth/login - Xác thực tài khoản và cấp JWT',
    ' */',
    'async function loginHandler(req, res) {',
    '  const { email, password } = req.body || {};',
    '  if (!email || !password) {',
    "    return res.status(400).json({ error: 'Email and password are required' });",
    '  }',
    '',
    '  const user = await verifyPassword(email, password);',
    '  if (!user) {',
    "    return res.status(401).json({ error: 'Invalid credentials' });",
    '  }',
    '',
    '  const accessToken = signAccessToken({',
    '    sub: user.id,',
    '    email: user.email,',
    '    role: user.role,',
    '  });',
    '',
    '  return res.json({ accessToken, user: { id: user.id, email: user.email } });',
    '}',
    '',
    "router.post('/login', loginHandler);",
    '',
    'module.exports = { router, loginHandler };',
  ].join('\n'),
  'server/services/authService.js': [
    "const crypto = require('crypto');",
    "const userRepo = require('../repositories/userRepository');",
    '',
    'function hashPassword(plain, salt) {',
    "  return crypto.scryptSync(plain, salt, 64).toString('hex');",
    '}',
    '',
    'function safeCompare(a, b) {',
    "  const bufA = Buffer.from(a, 'hex');",
    "  const bufB = Buffer.from(b, 'hex');",
    '  if (bufA.length !== bufB.length) return false;',
    '  return crypto.timingSafeEqual(bufA, bufB);',
    '}',
    '',
    'async function verifyPassword(email, plainPassword) {',
    '  const user = await userRepo.findByEmail(email);',
    '  if (!user || !user.passwordHash || !user.salt) {',
    '    return null;',
    '  }',
    '',
    '  const candidateHash = hashPassword(plainPassword, user.salt);',
    '  const isValid = safeCompare(candidateHash, user.passwordHash);',
    '  if (!isValid) {',
    '    return null;',
    '  }',
    '',
    '  return {',
    '    id: user.id,',
    '    email: user.email,',
    '    role: user.role,',
    '  };',
    '}',
    '',
    'module.exports = { verifyPassword, hashPassword };',
  ].join('\n'),
  'server/utils/jwt.js': [
    "const jwt = require('jsonwebtoken');",
    '',
    "const JWT_SECRET = process.env.JWT_SECRET || 'dev-secret-key';",
    "const JWT_EXPIRES_IN = process.env.JWT_EXPIRES_IN || '1h';",
    '',
    'function signAccessToken(payload) {',
    '  return jwt.sign(',
    '    {',
    '      sub: payload.sub,',
    '      email: payload.email,',
    '      role: payload.role,',
    '    },',
    '    JWT_SECRET,',
    '    {',
    '      expiresIn: JWT_EXPIRES_IN,',
    "      issuer: 'docs-portal-auth',",
    '    }',
    '  );',
    '}',
    '',
    'function verifyAccessToken(token) {',
    '  return jwt.verify(token, JWT_SECRET);',
    '}',
    '',
    'module.exports = { signAccessToken, verifyAccessToken };',
  ].join('\n'),
  'server/routes/user.js': [
    "const express = require('express');",
    "const { verifyAccessToken } = require('../utils/jwt');",
    "const userRepo = require('../repositories/userRepository');",
    '',
    'const router = express.Router();',
    '',
    'function extractBearerToken(req) {',
    "  const header = req.headers.authorization || '';",
    "  return header.startsWith('Bearer ') ? header.slice(7) : null;",
    '}',
    '',
    'async function getUserProfile(req, res) {',
    '  const token = extractBearerToken(req);',
    '  if (!token) {',
    "    return res.status(401).json({ error: 'Missing Bearer token' });",
    '  }',
    '',
    '  const claims = verifyAccessToken(token);',
    '  const profile = await userRepo.findById(claims.sub);',
    '  if (!profile) {',
    "    return res.status(404).json({ error: 'User not found' });",
    '  }',
    '',
    '  return res.json({ id: profile.id, email: profile.email, name: profile.name });',
    '}',
    '',
    "router.get('/me', getUserProfile);",
    '',
    'module.exports = { router, getUserProfile };',
  ].join('\n'),
};

interface RawCodePayload {
  code?: unknown;
  content?: unknown;
  source?: unknown;
  lines?: unknown;
  baseLine?: unknown;
  base_line?: unknown;
  startLine?: unknown;
  start_line?: unknown;
  data?: RawCodePayload;
}

function normalizePayload(
  raw: unknown,
  filePath: string,
  requestedStart: number,
  requestedEnd: number
): CodeSnippetResult {
  if (typeof raw === 'string') {
    const lineCount = raw.split(/\r?\n/).length;
    const expectedSlice = requestedEnd - requestedStart + 1;
    const baseLine =
      requestedStart > 1 && lineCount === expectedSlice ? requestedStart : 1;

    return {
      filePath,
      code: raw,
      startLine: requestedStart,
      endLine: requestedEnd,
      baseLine,
      source: 'api',
    };
  }

  const obj = ((raw as RawCodePayload)?.data ?? raw) as RawCodePayload | null;
  if (!obj || typeof obj !== 'object') {
    throw new Error('Phản hồi từ endpoint mã nguồn không hợp lệ.');
  }

  let code = '';
  if (typeof obj.code === 'string') {
    code = obj.code;
  } else if (typeof obj.content === 'string') {
    code = obj.content;
  } else if (typeof obj.source === 'string') {
    code = obj.source;
  } else if (Array.isArray(obj.lines)) {
    code = obj.lines
      .map((line) =>
        typeof line === 'object' && line !== null && 'content' in line
          ? String((line as { content?: unknown }).content ?? '')
          : String(line)
      )
      .join('\n');
  }

  if (code === undefined || code === null) {
    throw new Error('Endpoint mã nguồn không trả về nội dung code.');
  }

  const lineCount = code.split(/\r?\n/).length;
  const explicitBase =
    typeof obj.baseLine === 'number'
      ? obj.baseLine
      : typeof obj.base_line === 'number'
        ? obj.base_line
        : typeof obj.startLine === 'number'
          ? obj.startLine
          : undefined;

  const expectedSlice = requestedEnd - requestedStart + 1;
  const baseLine =
    explicitBase ??
    (requestedStart > 1 && lineCount === expectedSlice ? requestedStart : 1);

  return {
    filePath,
    code,
    startLine: requestedStart,
    endLine: requestedEnd,
    baseLine,
    source: 'api',
  };
}

/**
 * Lấy nội dung mã nguồn từ endpoint backend của Phúc.
 * Nếu endpoint chưa được triển khai hoặc lỗi kết nối, tự động fallback sang dữ liệu mẫu nếu có.
 */
export async function fetchCodeSnippet({
  filePath,
  startLine = 1,
  endLine = startLine,
  projectId,
  signal,
}: FetchCodeParams): Promise<CodeSnippetResult> {
  const normalizedStart = Math.max(1, startLine);
  const normalizedEnd = Math.max(normalizedStart, endLine);

  const params = new URLSearchParams({
    path: filePath,
    start: '1',
    projectId: projectId || '1',
  });

  const url = `${BASE_URL}${CODE_ENDPOINT}?${params.toString()}`;

  try {
    const response = await fetch(url, {
      signal,
      headers: buildAuthHeaders(undefined, false),
    });
    if (!response.ok) {
      if (response.status === 403) {
        notifyForbidden(FORBIDDEN_MESSAGE, CODE_ENDPOINT);
        throw new Error(FORBIDDEN_MESSAGE);
      }
      throw new Error(`HTTP ${response.status} ${response.statusText}`.trim());
    }

    const contentType = response.headers.get('content-type') || '';
    const raw = contentType.includes('application/json')
      ? await response.json()
      : await response.text();

    return normalizePayload(raw, filePath, normalizedStart, normalizedEnd);
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }

    const message = error instanceof Error ? error.message : 'Không thể tải mã nguồn';
    if (message === FORBIDDEN_MESSAGE) {
      throw error;
    }

    const mockCode = MOCK_SOURCE_FILES[filePath];
    if (mockCode !== undefined) {
      return {
        filePath,
        code: mockCode,
        startLine: normalizedStart,
        endLine: normalizedEnd,
        baseLine: 1,
        source: 'mock',
        fallbackReason: `Đang hiển thị dữ liệu mẫu cục bộ (${message}).`,
      };
    }

    throw new Error(`Không lấy được mã nguồn "${filePath}" từ backend (${message}).`);
  }
}
