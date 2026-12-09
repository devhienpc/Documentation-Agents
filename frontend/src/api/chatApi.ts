import { ApiError, apiFetch } from './client';
import { formatCitation, normalizeCitation, type ParsedCitation } from '../utils/parseCitation';

const BASE_URL = import.meta.env.VITE_API_URL || 'http://localhost:8080';
const CHAT_ENDPOINT = import.meta.env.VITE_CHAT_ENDPOINT || '/api/chat';

export const NOT_FOUND_CHAT_MESSAGE = 'Không tìm thấy chức năng này trong mã nguồn dự án';

export interface ProjectSummary {
  id: number;
  name: string;
  repoUrl?: string;
  latestCommitSha?: string;
  status?: string;
}

export interface SendChatParams {
  projectId: string | number;
  question: string;
  sessionId?: string;
  signal?: AbortSignal;
}

export interface ChatApiResult {
  answer: string;
  citations: ParsedCitation[];
  found: boolean;
}

interface RawChatResponse {
  answer?: unknown;
  message?: unknown;
  reply?: unknown;
  citations?: unknown;
  found?: unknown;
}

function deduplicateCitations(items: unknown): ParsedCitation[] {
  if (!Array.isArray(items)) {
    return [];
  }
  const seen = new Set<string>();
  const result: ParsedCitation[] = [];

  for (const item of items) {
    const normalized = normalizeCitation(item);
    if (!normalized) {
      continue;
    }
    const key = formatCitation(normalized.filePath, normalized.startLine, normalized.endLine);
    if (!seen.has(key)) {
      seen.add(key);
      result.push(normalized);
    }
  }
  return result;
}

/**
 * Lấy danh sách dự án đã phân tích từ backend để chọn ngữ cảnh hỏi đáp.
 */
export async function fetchProjects(signal?: AbortSignal): Promise<ProjectSummary[]> {
  const data = await apiFetch<unknown>('/api/projects', { signal });
  if (!Array.isArray(data)) {
    return [];
  }
  return data
    .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
    .map((item) => ({
      id: Number(item.id),
      name: String(item.name ?? `Dự án #${item.id}`),
      repoUrl: typeof item.repoUrl === 'string' ? item.repoUrl : undefined,
      latestCommitSha:
        typeof item.latestCommitSha === 'string' ? item.latestCommitSha : undefined,
      status: typeof item.status === 'string' ? item.status : undefined,
    }))
    .filter((item) => Number.isFinite(item.id) && item.id > 0);
}

/**
 * Gửi câu hỏi tới Backend Chat API và chuẩn hóa câu trả lời + danh sách citations hợp lệ.
 */
export async function sendChatMessage({
  projectId,
  question,
  sessionId,
  signal,
}: SendChatParams): Promise<ChatApiResult> {
  const parsedId = Number(projectId);
  const numericProjectId = Number.isFinite(parsedId) && parsedId > 0 ? parsedId : 1;

  let response: Response;
  try {
    response = await fetch(`${BASE_URL}${CHAT_ENDPOINT}`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        project_id: numericProjectId,
        projectId: numericProjectId,
        question,
        session_id: sessionId,
      }),
      signal,
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('aborted', 'Đã hủy yêu cầu hỏi đáp.');
    }
    throw new ApiError(
      'network',
      'Không thể kết nối tới máy chủ hỏi đáp. Vui lòng kiểm tra Backend đang chạy và thử lại.'
    );
  }

  if (!response.ok) {
    let serverMsg = '';
    try {
      const errJson = (await response.json()) as { message?: unknown; error?: unknown };
      if (typeof errJson?.message === 'string' && errJson.message.trim()) {
        serverMsg = errJson.message.trim();
      } else if (typeof errJson?.error === 'string' && errJson.error.trim()) {
        serverMsg = errJson.error.trim();
      }
    } catch {
      // Bỏ qua nếu body lỗi không phải JSON
    }

    if (response.status === 404) {
      throw new ApiError(
        'not_found',
        serverMsg || 'Endpoint hỏi đáp chưa sẵn sàng trên Backend (HTTP 404).',
        404
      );
    }
    throw new ApiError(
      'http',
      serverMsg || `Máy chủ trả về lỗi HTTP ${response.status}. Vui lòng thử lại sau.`,
      response.status
    );
  }

  let raw: RawChatResponse;
  try {
    raw = (await response.json()) as RawChatResponse;
  } catch {
    throw new ApiError('http', 'Phản hồi từ máy chủ hỏi đáp không đúng định dạng JSON.');
  }

  const found = typeof raw?.found === 'boolean' ? raw.found : true;
  if (!found) {
    return {
      answer: NOT_FOUND_CHAT_MESSAGE,
      citations: [],
      found: false,
    };
  }

  const rawAnswer =
    typeof raw?.answer === 'string'
      ? raw.answer
      : typeof raw?.message === 'string'
        ? raw.message
        : typeof raw?.reply === 'string'
          ? raw.reply
          : '';

  const answer = rawAnswer.trim();
  if (!answer) {
    return {
      answer: NOT_FOUND_CHAT_MESSAGE,
      citations: [],
      found: false,
    };
  }

  return {
    answer,
    citations: deduplicateCitations(raw?.citations),
    found: true,
  };
}
