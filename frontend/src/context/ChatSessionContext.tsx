import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from 'react';
import {
  fetchProjects,
  NOT_FOUND_CHAT_MESSAGE,
  sendChatMessage,
  type ProjectSummary,
} from '../api/chatApi';
import { ApiError, FORBIDDEN_MESSAGE } from '../api/client';
import type { ChatErrorInfo, ChatMessageItem } from '../components/ChatBox';
import { useOptionalAnalyzeContext } from './AnalyzeContext';
import { useOptionalAuth } from './AuthContext';

const CHAT_SESSION_STORAGE_KEY = 'docs_portal_chat_session_v1';
const CHAT_HISTORY_PREFIX = 'docs_portal_chat_history_v2:';

interface StoredChatState {
  projectId?: string;
  hasUserSelectedProject?: boolean;
  messagesByProject?: Record<string, ChatMessageItem[]>;
  draftByProject?: Record<string, string>;
  scrollTopByProject?: Record<string, number>;
  sessionId?: string;
}

function getLocalHistoryKey(userScope: string): string {
  return `${CHAT_HISTORY_PREFIX}${userScope || 'guest'}`;
}

function loadStoredChat(userScope: string): StoredChatState | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    const rawSession = window.sessionStorage.getItem(CHAT_SESSION_STORAGE_KEY);
    if (rawSession) {
      return JSON.parse(rawSession) as StoredChatState;
    }
  } catch {
    // Bỏ qua lỗi đọc sessionStorage
  }
  try {
    const rawLocal = window.localStorage.getItem(getLocalHistoryKey(userScope));
    if (rawLocal) {
      return JSON.parse(rawLocal) as StoredChatState;
    }
  } catch {
    // Bỏ qua lỗi đọc localStorage
  }
  return null;
}

function saveStoredChat(userScope: string, data: StoredChatState): void {
  if (typeof window === 'undefined') {
    return;
  }
  const serialized = JSON.stringify(data);
  try {
    window.sessionStorage.setItem(CHAT_SESSION_STORAGE_KEY, serialized);
  } catch {
    // Bỏ qua nếu vượt hạn mức sessionStorage
  }
  try {
    window.localStorage.setItem(getLocalHistoryKey(userScope), serialized);
  } catch {
    // Bỏ qua nếu vượt hạn mức localStorage
  }
}

function formatTimeNow(): string {
  return new Date().toLocaleTimeString('vi-VN', {
    hour: '2-digit',
    minute: '2-digit',
  });
}

/**
 * Chuyển lỗi API khi gọi Chat thành thông tin lỗi có phân biệt rõ nguồn lỗi
 * (mạng phía người dùng vs lỗi hệ thống/AI vs phân quyền/hết phiên).
 */
export function mapChatError(err: unknown): ChatErrorInfo {
  if (err instanceof ApiError) {
    if (err.code === 'NETWORK_OFFLINE' || err.kind === 'network') {
      return {
        code: 'NETWORK_OFFLINE',
        sourceType: 'user_network',
        sourceLabel: 'Lỗi mạng phía bạn',
        message:
          'Bạn đang offline hoặc mất kết nối mạng. Vui lòng kiểm tra đường truyền internet rồi bấm Gửi lại.',
      };
    }

    if (err.code === 'REQUEST_TIMEOUT') {
      return {
        code: 'REQUEST_TIMEOUT',
        sourceType: 'system',
        sourceLabel: 'Lỗi hệ thống / Quá thời gian chờ',
        message:
          err.message ||
          'Yêu cầu hỏi đáp mất quá nhiều thời gian phản hồi. Câu hỏi đã được giữ lại, bạn có thể bấm Gửi lại.',
        requestId: err.requestId,
      };
    }

    if (err.code === 'GATEWAY_TIMEOUT' || err.status === 504) {
      return {
        code: 'GATEWAY_TIMEOUT',
        sourceType: 'system',
        sourceLabel: 'Lỗi hệ thống (504 Gateway Timeout)',
        message:
          err.message ||
          'Máy chủ xử lý AI quá thời gian chờ. Vui lòng bấm Gửi lại sau ít giây.',
        requestId: err.requestId,
      };
    }

    if (
      err.code === 'AI_OVERLOADED' ||
      err.code === 'SERVICE_UNAVAILABLE' ||
      err.kind === 'rate_limit' ||
      err.status === 429 ||
      err.status === 503
    ) {
      const wait = err.retryAfter ?? err.retryAfterSeconds;
      const waitHint = wait ? ` Vui lòng thử lại sau ${wait} giây.` : ' Vui lòng bấm Gửi lại sau ít giây.';
      return {
        code: err.code,
        sourceType: 'system',
        sourceLabel: 'Lỗi hệ thống (AI quá tải)',
        message: `Hệ thống AI hiện đang quá tải hoặc tạm gián đoạn.${waitHint}`,
        retryAfterSeconds: wait,
        requestId: err.requestId,
      };
    }

    if (err.code === 'AI_INVALID_RESPONSE') {
      return {
        code: 'AI_INVALID_RESPONSE',
        sourceType: 'system',
        sourceLabel: 'Lỗi hệ thống (AI trả sai định dạng)',
        message:
          err.message || 'AI trả về phản hồi không đúng định dạng mong đợi. Vui lòng bấm Gửi lại.',
        requestId: err.requestId,
      };
    }

    if (err.code === 'FORBIDDEN' || err.kind === 'forbidden') {
      return {
        code: 'FORBIDDEN',
        sourceType: 'auth',
        sourceLabel: 'Không có quyền truy cập',
        message: err.message || FORBIDDEN_MESSAGE,
        requestId: err.requestId,
      };
    }

    if (err.code === 'SESSION_EXPIRED' || err.kind === 'auth') {
      return {
        code: 'SESSION_EXPIRED',
        sourceType: 'auth',
        sourceLabel: 'Hết phiên đăng nhập',
        message:
          err.message || 'Phiên đăng nhập đã hết hạn. Đang chuyển về trang đăng nhập...',
        requestId: err.requestId,
      };
    }

    return {
      code: err.code,
      sourceType: 'system',
      sourceLabel: 'Lỗi hệ thống',
      message: err.message || 'Máy chủ gặp sự cố khi trả lời câu hỏi. Vui lòng bấm Gửi lại.',
      requestId: err.requestId,
    };
  }

  return {
    sourceType: 'system',
    sourceLabel: 'Lỗi hệ thống',
    message:
      err instanceof Error && err.message
        ? err.message
        : 'Không thể nhận câu trả lời từ Backend. Vui lòng bấm Gửi lại.',
  };
}

export interface ChatSessionContextValue {
  projects: ProjectSummary[];
  projectId: string;
  selectProject: (id: string) => void;
  messages: ChatMessageItem[];
  draft: string;
  setDraft: (text: string) => void;
  scrollTop: number;
  setScrollTop: (top: number) => void;
  isLoading: boolean;
  chatError: ChatErrorInfo | null;
  dismissError: () => void;
  canRetry: boolean;
  sendMessage: (text: string) => void;
  retryLast: () => void;
  clearConversation: () => void;
  refreshProjects: () => void;
}

const ChatSessionContext = createContext<ChatSessionContextValue | null>(null);

/**
 * Provider cấp toàn ứng dụng giữ nguyên lịch sử hội thoại, câu đang gõ dở,
 * khôi phục lịch sử khi F5 và bảo toàn câu hỏi khi gửi lỗi để bấm Gửi lại.
 */
export function ChatSessionProvider({ children }: { children: ReactNode }) {
  const analyzeCtx = useOptionalAnalyzeContext();
  const auth = useOptionalAuth();
  const userScope =
    auth?.user?.username ||
    auth?.user?.email ||
    (auth?.user?.id ? String(auth.user.id) : 'guest');
  const canAccessChat = auth ? auth.isAuthenticated && auth.hasRole('DEV', 'ADMIN') : true;

  const initialStored = useMemo(() => loadStoredChat(userScope), [userScope]);

  const [projects, setProjects] = useState<ProjectSummary[]>([]);
  const [projectId, setProjectId] = useState<string>(initialStored?.projectId || '1');
  const [hasUserSelectedProject, setHasUserSelectedProject] = useState<boolean>(
    Boolean(initialStored?.hasUserSelectedProject)
  );
  const [messagesByProject, setMessagesByProject] = useState<Record<string, ChatMessageItem[]>>(
    initialStored?.messagesByProject ?? {}
  );
  const [draftByProject, setDraftByProject] = useState<Record<string, string>>(
    initialStored?.draftByProject ?? {}
  );
  const [scrollTopByProject, setScrollTopByProject] = useState<Record<string, number>>(
    initialStored?.scrollTopByProject ?? {}
  );
  const [loadingByProject, setLoadingByProject] = useState<Record<string, boolean>>({});
  const [errorByProject, setErrorByProject] = useState<Record<string, ChatErrorInfo | null>>({});
  const [lastQuestionByProject, setLastQuestionByProject] = useState<Record<string, string | null>>(
    {}
  );

  const sessionId = useMemo(
    () => initialStored?.sessionId || `session-${Date.now()}`,
    [initialStored]
  );
  const abortByProjectRef = useRef<Record<string, AbortController | null>>({});
  const hydratedScopeRef = useRef<string>(userScope);

  useEffect(() => {
    if (hydratedScopeRef.current === userScope) {
      return;
    }
    hydratedScopeRef.current = userScope;
    const restored = loadStoredChat(userScope);
    if (!restored) {
      return;
    }
    setProjectId(restored.projectId || '1');
    setHasUserSelectedProject(Boolean(restored.hasUserSelectedProject));
    setMessagesByProject(restored.messagesByProject ?? {});
    setDraftByProject(restored.draftByProject ?? {});
    setScrollTopByProject(restored.scrollTopByProject ?? {});
  }, [userScope]);

  useEffect(() => {
    const controllers = abortByProjectRef.current;
    return () => {
      Object.values(controllers).forEach((ctrl) => ctrl?.abort());
    };
  }, []);

  useEffect(() => {
    saveStoredChat(userScope, {
      projectId,
      hasUserSelectedProject,
      messagesByProject,
      draftByProject,
      scrollTopByProject,
      sessionId,
    });
  }, [
    userScope,
    projectId,
    hasUserSelectedProject,
    messagesByProject,
    draftByProject,
    scrollTopByProject,
    sessionId,
  ]);

  const loadProjectsList = useCallback(
    (signal?: AbortSignal) => {
      fetchProjects(signal)
        .then((list) => {
          if (signal?.aborted || list.length === 0) {
            return;
          }
          setProjects(list);
          setProjectId((prev) => {
            const exists = list.some((p) => String(p.id) === prev);
            if (hasUserSelectedProject && exists) {
              return prev;
            }
            const analyzedProjectId = (
              analyzeCtx?.state.result as { project_id?: number } | undefined
            )?.project_id;
            if (analyzedProjectId && list.some((p) => p.id === analyzedProjectId)) {
              return String(analyzedProjectId);
            }
            if (exists && (messagesByProject[prev]?.length ?? 0) > 0) {
              return prev;
            }
            return String(list[list.length - 1].id);
          });
        })
        .catch(() => {
          // Giữ fallback projectId hiện tại nếu backend tạm thời chưa phản hồi
        });
    },
    [analyzeCtx?.state.result, hasUserSelectedProject, messagesByProject]
  );

  useEffect(() => {
    if (!canAccessChat) {
      return;
    }
    const controller = new AbortController();
    loadProjectsList(controller.signal);
    return () => controller.abort();
  }, [canAccessChat, loadProjectsList]);

  const analyzedProjectId = (analyzeCtx?.state.result as { project_id?: number } | undefined)
    ?.project_id;
  useEffect(() => {
    if (analyzedProjectId && analyzedProjectId > 0) {
      loadProjectsList();
    }
  }, [analyzedProjectId, loadProjectsList]);

  const selectProject = useCallback((nextId: string) => {
    setProjectId(nextId);
    setHasUserSelectedProject(true);
  }, []);

  const setDraft = useCallback(
    (text: string) => {
      setDraftByProject((prev) => ({ ...prev, [projectId]: text }));
    },
    [projectId]
  );

  const setScrollTop = useCallback(
    (top: number) => {
      setScrollTopByProject((prev) =>
        prev[projectId] === top ? prev : { ...prev, [projectId]: top }
      );
    },
    [projectId]
  );

  const dismissError = useCallback(() => {
    setErrorByProject((prev) => ({ ...prev, [projectId]: null }));
  }, [projectId]);

  const clearConversation = useCallback(() => {
    abortByProjectRef.current[projectId]?.abort();
    abortByProjectRef.current[projectId] = null;
    setMessagesByProject((prev) => ({ ...prev, [projectId]: [] }));
    setErrorByProject((prev) => ({ ...prev, [projectId]: null }));
    setLastQuestionByProject((prev) => ({ ...prev, [projectId]: null }));
    setLoadingByProject((prev) => ({ ...prev, [projectId]: false }));
  }, [projectId]);

  const sendQuestionForProject = useCallback(
    async (targetProjectId: string, text: string, appendUserMessage: boolean) => {
      const trimmed = text.trim();
      if (!trimmed || loadingByProject[targetProjectId]) {
        return;
      }

      abortByProjectRef.current[targetProjectId]?.abort();
      const controller = new AbortController();
      abortByProjectRef.current[targetProjectId] = controller;

      setHasUserSelectedProject(true);
      setErrorByProject((prev) => ({ ...prev, [targetProjectId]: null }));
      setLastQuestionByProject((prev) => ({ ...prev, [targetProjectId]: trimmed }));
      setLoadingByProject((prev) => ({ ...prev, [targetProjectId]: true }));

      if (appendUserMessage) {
        const userMessage: ChatMessageItem = {
          id: `user-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          role: 'user',
          content: trimmed,
          timestamp: formatTimeNow(),
        };
        setMessagesByProject((prev) => ({
          ...prev,
          [targetProjectId]: [...(prev[targetProjectId] ?? []), userMessage],
        }));
      }

      try {
        const reply = await sendChatMessage({
          projectId: targetProjectId,
          question: trimmed,
          sessionId: `${sessionId}-p${targetProjectId}`,
          signal: controller.signal,
        });

        if (controller.signal.aborted) {
          return;
        }

        const assistantMessage: ChatMessageItem = {
          id: `assistant-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          role: 'assistant',
          content: reply.found ? reply.answer : NOT_FOUND_CHAT_MESSAGE,
          citations: reply.found ? reply.citations : undefined,
          notFound: !reply.found,
          warning: reply.warning,
          unverifiedCitationsRemoved: reply.unverifiedCitationsRemoved,
          toolCallsCount: reply.toolCallsCount,
          timestamp: formatTimeNow(),
        };

        setMessagesByProject((prev) => ({
          ...prev,
          [targetProjectId]: [...(prev[targetProjectId] ?? []), assistantMessage],
        }));
        setLastQuestionByProject((prev) => ({ ...prev, [targetProjectId]: null }));
        setDraftByProject((prev) =>
          (prev[targetProjectId] ?? '').trim() === trimmed
            ? { ...prev, [targetProjectId]: '' }
            : prev
        );
      } catch (err) {
        if (err instanceof ApiError && err.kind === 'aborted') {
          return;
        }
        setErrorByProject((prev) => ({ ...prev, [targetProjectId]: mapChatError(err) }));
        // Giữ lại nội dung câu hỏi đã gõ vào ô nhập liệu để người dùng có thể sửa hoặc bấm Gửi lại
        setDraftByProject((prev) =>
          (prev[targetProjectId] ?? '').trim()
            ? prev
            : { ...prev, [targetProjectId]: trimmed }
        );
      } finally {
        if (!controller.signal.aborted) {
          setLoadingByProject((prev) => ({ ...prev, [targetProjectId]: false }));
        }
      }
    },
    [loadingByProject, sessionId]
  );

  const sendMessage = useCallback(
    (text: string) => {
      void sendQuestionForProject(projectId, text, true);
    },
    [projectId, sendQuestionForProject]
  );

  const retryLast = useCallback(() => {
    const lastQ = lastQuestionByProject[projectId] || draftByProject[projectId]?.trim();
    if (lastQ) {
      const messagesForProj = messagesByProject[projectId] ?? [];
      const lastMsg = messagesForProj[messagesForProj.length - 1];
      const alreadyAppended = lastMsg?.role === 'user' && lastMsg.content.trim() === lastQ;
      void sendQuestionForProject(projectId, lastQ, !alreadyAppended);
    }
  }, [draftByProject, lastQuestionByProject, messagesByProject, projectId, sendQuestionForProject]);

  const refreshProjects = useCallback(() => {
    if (!canAccessChat) {
      return;
    }
    loadProjectsList();
  }, [canAccessChat, loadProjectsList]);

  const messages = messagesByProject[projectId] ?? [];
  const draft = draftByProject[projectId] ?? '';
  const scrollTop = scrollTopByProject[projectId] ?? 0;
  const isLoading = Boolean(loadingByProject[projectId]);
  const chatError = errorByProject[projectId] ?? null;
  const canRetry = Boolean(lastQuestionByProject[projectId] || draft.trim());

  const value = useMemo<ChatSessionContextValue>(
    () => ({
      projects,
      projectId,
      selectProject,
      messages,
      draft,
      setDraft,
      scrollTop,
      setScrollTop,
      isLoading,
      chatError,
      dismissError,
      canRetry,
      sendMessage,
      retryLast,
      clearConversation,
      refreshProjects,
    }),
    [
      projects,
      projectId,
      selectProject,
      messages,
      draft,
      setDraft,
      scrollTop,
      setScrollTop,
      isLoading,
      chatError,
      dismissError,
      canRetry,
      sendMessage,
      retryLast,
      clearConversation,
      refreshProjects,
    ]
  );

  return <ChatSessionContext.Provider value={value}>{children}</ChatSessionContext.Provider>;
}

export function useChatSession(): ChatSessionContextValue {
  const ctx = useContext(ChatSessionContext);
  if (!ctx) {
    throw new Error('useChatSession phải được dùng bên trong <ChatSessionProvider>');
  }
  return ctx;
}
