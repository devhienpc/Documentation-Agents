import {
  ApiError,
  apiFetch,
  BASE_URL,
  buildAuthHeaders,
  extractServerErrorMessage,
  FORBIDDEN_MESSAGE,
} from './client';
import { notifyForbidden, notifyUnauthorized } from '../utils/authStorage';
import { formatCitation, normalizeCitation, type ParsedCitation } from '../utils/parseCitation';

const CHAT_ENDPOINT = import.meta.env.VITE_CHAT_ENDPOINT || '/api/chat';
const CHAT_TIMEOUT_MS = 60_000;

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
  warning?: string;
  unverifiedCitationsRemoved?: number;
  toolCallsCount?: number;
  promptVersion?: string;
  model?: string;
  tokensUsed?: number;
}

interface RawChatResponse {
  answer?: unknown;
  message?: unknown;
  reply?: unknown;
  citations?: unknown;
  found?: unknown;
  warning?: unknown;
  unverifiedCitationsRemoved?: unknown;
  unverified_citations_removed?: unknown;
  toolCallsCount?: unknown;
  tool_calls_count?: unknown;
  promptVersion?: unknown;
  prompt_version?: unknown;
  model?: unknown;
  tokensUsed?: unknown;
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
 * Gửi câu hỏi tới Backend Chat v2 API, xử lý timeout, 403/401, found=false
 * và trích xuất warning/toolCallsCount cùng danh sách citations hợp lệ/chưa xác minh.
 */
export async function sendChatMessage({
  projectId,
  question,
  sessionId,
  signal,
}: SendChatParams): Promise<ChatApiResult> {
  const parsedId = Number(projectId);
  const numericProjectId = Number.isFinite(parsedId) && parsedId > 0 ? parsedId : 1;

  const controller = new AbortController();
  let timedOut = false;
  const timeoutId = globalThis.setTimeout(() => {
    timedOut = true;
    controller.abort();
  }, CHAT_TIMEOUT_MS);

  const onExternalAbort = () => controller.abort();
  signal?.addEventListener('abort', onExternalAbort, { once: true });

  let response: Response;
  try {
    response = await fetch(`${BASE_URL}${CHAT_ENDPOINT}`, {
      method: 'POST',
      headers: buildAuthHeaders(),
      body: JSON.stringify({
        project_id: numericProjectId,
        projectId: numericProjectId,
        question,
        session_id: sessionId,
      }),
      signal: controller.signal,
    });
  } catch (err) {
    if (timedOut) {
      throw new ApiError(
        'timeout',
        'Yêu cầu hỏi đáp vượt quá thời gian chờ (60 giây). AI có thể đang quá tải, vui lòng bấm Thử lại.'
      );
    }
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('aborted', 'Đã hủy yêu cầu hỏi đáp.');
    }
    throw new ApiError(
      'network',
      'Không thể kết nối tới máy chủ hỏi đáp. Vui lòng kiểm tra Backend đang chạy và thử lại.'
    );
  } finally {
    globalThis.clearTimeout(timeoutId);
    signal?.removeEventListener('abort', onExternalAbort);
  }

  if (!response.ok) {
    const serverMsg = await extractServerErrorMessage(response);

    if (response.status === 401) {
      notifyUnauthorized();
      throw new ApiError(
        'auth',
        serverMsg || 'Phiên đăng nhập đã hết hạn hoặc bạn chưa đăng nhập.',
        401
      );
    }
    if (response.status === 403) {
      notifyForbidden(serverMsg || FORBIDDEN_MESSAGE, CHAT_ENDPOINT);
      throw new ApiError('forbidden', serverMsg || FORBIDDEN_MESSAGE, 403);
    }
    if (response.status === 404) {
      throw new ApiError(
        'not_found',
        serverMsg || 'Endpoint hỏi đáp chưa sẵn sàng trên Backend (HTTP 404).',
        404
      );
    }
    if (response.status === 408 || response.status === 504) {
      throw new ApiError(
        'timeout',
        serverMsg || 'Máy chủ AI xử lý quá thời gian chờ. Vui lòng bấm Thử lại.',
        response.status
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

  const warning =
    typeof raw?.warning === 'string' && raw.warning.trim() ? raw.warning.trim() : undefined;
  const rawRemoved = raw?.unverifiedCitationsRemoved ?? raw?.unverified_citations_removed;
  const unverifiedCitationsRemoved =
    typeof rawRemoved === 'number' && rawRemoved > 0 ? rawRemoved : undefined;
  const rawTools = raw?.toolCallsCount ?? raw?.tool_calls_count;
  const toolCallsCount =
    typeof rawTools === 'number' && rawTools > 0 ? rawTools : undefined;
  const promptVersion =
    typeof raw?.promptVersion === 'string'
      ? raw.promptVersion
      : typeof raw?.prompt_version === 'string'
        ? raw.prompt_version
        : undefined;
  const model = typeof raw?.model === 'string' ? raw.model : undefined;
  const tokensUsed =
    typeof raw?.tokensUsed === 'number' && raw.tokensUsed >= 0 ? raw.tokensUsed : undefined;

  const found = typeof raw?.found === 'boolean' ? raw.found : true;
  if (!found) {
    const notFoundResult: ChatApiResult = {
      answer: NOT_FOUND_CHAT_MESSAGE,
      citations: [],
      found: false,
    };
    if (warning) notFoundResult.warning = warning;
    if (toolCallsCount !== undefined) notFoundResult.toolCallsCount = toolCallsCount;
    if (tokensUsed !== undefined) notFoundResult.tokensUsed = tokensUsed;
    return notFoundResult;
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

  const result: ChatApiResult = {
    answer,
    citations: deduplicateCitations(raw?.citations),
    found: true,
  };
  if (warning) result.warning = warning;
  if (unverifiedCitationsRemoved !== undefined) {
    result.unverifiedCitationsRemoved = unverifiedCitationsRemoved;
  }
  if (toolCallsCount !== undefined) result.toolCallsCount = toolCallsCount;
  if (promptVersion) result.promptVersion = promptVersion;
  if (model) result.model = model;
  if (tokensUsed !== undefined) result.tokensUsed = tokensUsed;

  return result;
}
