import { useState } from 'react';
import ChatBox, { type ChatMessageItem } from '../components/ChatBox';
import CodeViewer from '../components/CodeViewer';
import { useCodeViewer } from '../context/CodeViewerContext';
import {
  buildStaticAssistantReply,
  INITIAL_STATIC_MESSAGES,
  STATIC_CHAT_PROMPTS,
} from '../data/staticDemoData';

/**
 * Trang hỏi đáp mã nguồn: hiển thị ChatBox tĩnh bên trái và CodeViewer bên phải.
 * Khi bấm vào bất kỳ citation [file_path:start-end] nào, CodeViewer tự tải, tô sáng và cuộn tới dòng tương ứng.
 */
export default function ChatPage() {
  const [messages, setMessages] = useState<ChatMessageItem[]>(INITIAL_STATIC_MESSAGES);
  const [isLoading, setIsLoading] = useState(false);
  const { state: codeState, closeCode } = useCodeViewer();

  const handleSendMessage = (text: string) => {
    const userMessage: ChatMessageItem = {
      id: `user-${Date.now()}`,
      role: 'user',
      content: text,
      timestamp: 'Vừa xong',
    };

    setMessages((prev) => [...prev, userMessage]);
    setIsLoading(true);

    window.setTimeout(() => {
      const reply = buildStaticAssistantReply(text);
      setMessages((prev) => [...prev, reply]);
      setIsLoading(false);
    }, 220);
  };

  return (
    <div className="split-workspace">
      <div className="split-workspace__primary">
        <ChatBox
          projectId="demo-docs-portal"
          messages={messages}
          isLoading={isLoading}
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
