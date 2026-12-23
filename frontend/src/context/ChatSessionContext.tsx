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
import { ApiError } from '../api/client';
import type { ChatMessageItem } from '../components/ChatBox';
import { useOptionalAnalyzeContext } from './AnalyzeContext';
import { useOptionalAuth } from './AuthContext';

const CHAT_STORAGE_KEY = 'docs_portal_chat_session_v1';

interface StoredChatState {
  projectId?: string;
  hasUserSelectedProject?: boolean;
  messagesByProject?: Record<string, ChatMessageItem[]>;
  draftByProject?: Record<string, string>;
  scrollTopByProject?: Record<string, number>;
  sessionId?: string;
}

function loadStoredChat(): StoredChatState | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    const raw = window.sessionStorage.getItem(CHAT_STORAGE_KEY);
    if (!raw) {
      return null;
    }
    return JSON.parse(raw) as StoredChatState;
  } catch {
    return null;
  }
}

function saveStoredChat(data: StoredChatState): void {
  if (typeof window === 'undefined') {
    return;
  }
  try {
    window.sessionStorage.setItem(CHAT_STORAGE_KEY, JSON.stringify(data));
  } catch {
    // Bỏ qua nếu vượt hạn mức sessionStorage
  }
}

function formatTimeNow(): string {
  return new Date().toLocaleTimeString('vi-VN', {
    hour: '2-digit',
    minute: '2-digit',
  });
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
  chatError: string | null;
  dismissError: () => void;
  canRetry: boolean;
  sendMessage: (text: string) => void;
  retryLast: () => void;
  clearConversation: () => void;
  refreshProjects: () => void;
}

const ChatSessionContext = createContext<ChatSessionContextValue | null>(null);

/**
 * Provider cấp toàn ứng dụng giữ nguyên lịch sử hội thoại, câu đang gõ dở
 * và request hỏi đáp đang chờ phản hồi khi người dùng chuyển qua lại giữa các tab.
 */
export function ChatSessionProvider({ children }: { children: ReactNode }) {
  const initialStored = useMemo(() => loadStoredChat(), []);
  const analyzeCtx = useOptionalAnalyzeContext();
  const auth = useOptionalAuth();
  const canAccessChat = auth ? auth.isAuthenticated && auth.hasRole('DEV', 'ADMIN') : true;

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
  const [errorByProject, setErrorByProject] = useState<Record<string, string | null>>({});
  const [lastQuestionByProject, setLastQuestionByProject] = useState<Record<string, string | null>>(
    {}
  );

  const sessionId = useMemo(
    () => initialStored?.sessionId || `session-${Date.now()}`,
    [initialStored]
  );
  const abortByProjectRef = useRef<Record<string, AbortController | null>>({});

  useEffect(() => {
    const controllers = abortByProjectRef.current;
    return () => {
      Object.values(controllers).forEach((ctrl) => ctrl?.abort());
    };
  }, []);

  useEffect(() => {
    saveStoredChat({
      projectId,
      hasUserSelectedProject,
      messagesByProject,
      draftByProject,
      scrollTopByProject,
      sessionId,
    });
  }, [projectId, hasUserSelectedProject, messagesByProject, draftByProject, scrollTopByProject, sessionId]);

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

  // Khi người dùng vừa phân tích xong một dự án mới ở Trang chủ, tự đồng bộ danh sách dự án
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
      } catch (err) {
        if (err instanceof ApiError && err.kind === 'aborted') {
          return;
        }
        const friendlyMessage =
          err instanceof Error && err.message
            ? err.message
            : 'Không thể nhận câu trả lời từ Backend. Vui lòng thử lại.';
        setErrorByProject((prev) => ({ ...prev, [targetProjectId]: friendlyMessage }));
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
    const lastQ = lastQuestionByProject[projectId];
    if (lastQ) {
      void sendQuestionForProject(projectId, lastQ, false);
    }
  }, [lastQuestionByProject, projectId, sendQuestionForProject]);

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
  const canRetry = Boolean(lastQuestionByProject[projectId]);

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
