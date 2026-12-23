import { useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import ChatBox from '../components/ChatBox';
import CodeViewer from '../components/CodeViewer';
import { useChatSession } from '../context/ChatSessionContext';
import { useCodeViewer } from '../context/CodeViewerContext';
import { STATIC_CHAT_PROMPTS } from '../data/staticDemoData';

/**
 * Trang hỏi đáp mã nguồn: hiển thị ChatBox nối Backend API bên trái và CodeViewer bên phải.
 * Lịch sử hội thoại, nội dung đang gõ và request đang chờ được giữ bền vững qua ChatSessionProvider
 * khi người dùng chuyển qua lại giữa các tab (Tài liệu, Trang chủ, Drift...).
 */
export default function ChatPage() {
  const navigate = useNavigate();
  const {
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
  } = useChatSession();

  const { state: codeState, closeCode } = useCodeViewer();

  useEffect(() => {
    refreshProjects();
  }, [refreshProjects]);

  const handleBack = () => {
    if (window.history.length > 1) {
      navigate(-1);
    } else {
      navigate(`/docs/${encodeURIComponent(projectId)}`);
    }
  };

  return (
    <div className="split-workspace">
      <div className="split-workspace__primary">
        <ChatBox
          projectId={projectId}
          projects={projects}
          onProjectChange={selectProject}
          messages={messages}
          draftValue={draft}
          onDraftChange={setDraft}
          initialScrollTop={scrollTop}
          onScrollPositionChange={setScrollTop}
          onBack={handleBack}
          isLoading={isLoading}
          error={chatError}
          onDismissError={dismissError}
          onRetryLast={canRetry ? retryLast : undefined}
          onClearMessages={messages.length > 0 ? clearConversation : undefined}
          onSendMessage={sendMessage}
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
