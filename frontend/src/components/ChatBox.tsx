export interface ChatMessageItem {
  id: string;
  role: 'user' | 'assistant';
  content: string;
}

export interface ChatBoxProps {
  /** ID dự án đang hỏi đáp */
  projectId: string;
  /** Danh sách tin nhắn trong phiên chat */
  messages: ChatMessageItem[];
  /** Trạng thái đang chờ phản hồi từ AI */
  isLoading?: boolean;
  /** Callback gửi câu hỏi mới */
  onSendMessage: (message: string) => void;
  /** Callback khi người dùng bấm vào trích dẫn [file:start-end] trong câu trả lời */
  onCitationClick?: (citation: string) => void;
}

/**
 * Component khung chat hỏi đáp mã nguồn có trích dẫn.
 * TODO: Hiển thị lịch sử chat, ô nhập liệu và link trích dẫn bấm được.
 */
export default function ChatBox(_props: ChatBoxProps) {
  return (
    <div>
      {/* TODO: Giao diện danh sách tin nhắn và form gửi câu hỏi */}
      <p>ChatBox (TODO)</p>
    </div>
  );
}
