import { ApiError, apiFetch } from './client';
import { formatCitation, normalizeCitation, type ParsedCitation } from '../utils/parseCitation';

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
 * Gửi câu hỏi tới Backend Chat v2 API qua lớp `apiFetch` dùng chung
 * (timeout 75s, phát hiện offline, xử lý 401/403/429/503/504 và mã lỗi chuẩn).
 */
export async function sendChatMessage({
  projectId,
  question,
  sessionId,
  signal,
}: SendChatParams): Promise<ChatApiResult> {
  const parsedId = Number(projectId);
  const numericProjectId = Number.isFinite(parsedId) && parsedId > 0 ? parsedId : 1;

  const raw = await apiFetch<RawChatResponse>(CHAT_ENDPOINT, {
    method: 'POST',
    requestType: 'chat',
    body: JSON.stringify({
      project_id: numericProjectId,
      projectId: numericProjectId,
      question,
      session_id: sessionId,
    }),
    signal,
  });

  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new ApiError(
      'http',
      'AI trả về phản hồi không đúng định dạng. Vui lòng bấm Gửi lại.',
      502,
      undefined,
      { code: 'AI_INVALID_RESPONSE', source: 'system' }
    );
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
