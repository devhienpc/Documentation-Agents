import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  fetchProjects,
  NOT_FOUND_CHAT_MESSAGE,
  sendChatMessage,
  type ProjectSummary,
} from '../api/chatApi';
import { ApiError } from '../api/client';
import ChatBox, { type ChatMessageItem } from '../components/ChatBox';
import CodeViewer from '../components/CodeViewer';
import { useCodeViewer } from '../context/CodeViewerContext';
import { STATIC_CHAT_PROMPTS } from '../data/staticDemoData';

function formatTimeNow(): string {
  return new Date().toLocaleTimeString('vi-VN', {
    hour: '2-digit',
    minute: '2-digit',
  });
}

/**
 * Trang hỏi đáp mã nguồn: hiển thị ChatBox nối Backend API bên trái và CodeViewer bên phải.
 * Khi bấm vào bất kỳ citation [file_path:start-end] nào, gọi openCode() để CodeViewer tải, tô sáng và cuộn tới dòng tương ứng.
 */
export default function ChatPage() {
  const [projects, setProjects] = useState<ProjectSummary[]>([]);
  const [projectId, setProjectId] = useState<string>('1');
  const [messages, setMessages] = useState<ChatMessageItem[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [chatError, setChatError] = useState<string | null>(null);
  const [lastQuestion, setLastQuestion] = useState<string | null>(null);

  const sessionId = useMemo(() => `session-${Date.now()}`, []);
  const abortRef = useRef<AbortController | null>(null);
  const { state: codeState, closeCode } = useCodeViewer();

  useEffect(() => {
    const controller = new AbortController();
    fetchProjects(controller.signal)
      .then((list) => {
        if (!controller.signal.aborted && list.length > 0) {
          setProjects(list);
          setProjectId(String(list[list.length - 1].id));
        }
      })
      .catch(() => {
        // Giữ fallback projectId='1' nếu chưa có dự án hoặc backend tạm thời chưa phản hồi
      });

    return () => {
      controller.abort();
      abortRef.current?.abort();
    };
  }, []);

  const sendQuestion = useCallback(
    async (text: string, appendUserMessage: boolean) => {
      const trimmed = text.trim();
      if (!trimmed || isLoading) {
        return;
      }

      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;

      setChatError(null);
      setLastQuestion(trimmed);
      setIsLoading(true);

      if (appendUserMessage) {
        const userMessage: ChatMessageItem = {
          id: `user-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
          role: 'user',
          content: trimmed,
          timestamp: formatTimeNow(),
        };
        setMessages((prev) => [...prev, userMessage]);
      }

      try {
        const reply = await sendChatMessage({
          projectId,
          question: trimmed,
          sessionId,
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
          timestamp: formatTimeNow(),
        };

        setMessages((prev) => [...prev, assistantMessage]);
        setLastQuestion(null);
      } catch (err) {
        if (err instanceof ApiError && err.kind === 'aborted') {
          return;
        }
        const friendlyMessage =
          err instanceof Error && err.message
            ? err.message
            : 'Không thể nhận câu trả lời từ Backend. Vui lòng thử lại.';
        setChatError(friendlyMessage);
      } finally {
        if (!controller.signal.aborted) {
          setIsLoading(false);
        }
      }
    },
    [isLoading, projectId, sessionId]
  );

  const handleSendMessage = useCallback(
    (text: string) => {
      void sendQuestion(text, true);
    },
    [sendQuestion]
  );

  const handleRetryLast = useCallback(() => {
    if (lastQuestion) {
      void sendQuestion(lastQuestion, false);
    }
  }, [lastQuestion, sendQuestion]);

  return (
    <div className="split-workspace">
      <div className="split-workspace__primary">
        <ChatBox
          projectId={projectId}
          projects={projects}
          onProjectChange={setProjectId}
          messages={messages}
          isLoading={isLoading}
          error={chatError}
          onDismissError={() => setChatError(null)}
          onRetryLast={lastQuestion ? handleRetryLast : undefined}
          onSendMessage={handleSendMessage}
          quickPrompts={STATIC_CHAT_PROMPTS}
        />
      </div>

      <div className="split-workspace__secondary">
        <CodeViewer
          filePath={codeState.filePath}
          code={codeState.code}
          startLine={codeState.startLine}
          endLine={codeState.endLine}
          baseLine={codeState.baseLine}
          isLoading={codeState.isLoading}
          error={codeState.error}
          source={codeState.source}
          fallbackReason={codeState.fallbackReason}
          scrollKey={codeState.requestId}
          onClose={codeState.isOpen ? closeCode : undefined}
        />
      </div>
    </div>
  );
}
