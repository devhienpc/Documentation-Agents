import { useMemo, useState, type FormEvent, type KeyboardEvent } from 'react';
import {
  extractCitations,
  formatCitation,
  splitTextWithCitations,
  type ParsedCitation,
} from '../utils/parseCitation';
import CitationLink from './CitationLink';

export interface ChatMessageItem {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  citations?: ParsedCitation[];
  notFound?: boolean;
  timestamp?: string;
}

export interface ChatBoxProps {
  /** ID dự án đang hỏi đáp */
  projectId: string;
  /** Danh sách tin nhắn trong phiên chat */
  messages: ChatMessageItem[];
  /** Trạng thái đang chờ phản hồi */
  isLoading?: boolean;
  /** Callback gửi câu hỏi mới */
  onSendMessage: (message: string) => void;
  /** Callback khi người dùng bấm vào trích dẫn [file:start-end] trong câu trả lời */
  onCitationClick?: (citation: string) => void;
  /** Danh sách gợi ý câu hỏi nhanh để kiểm thử UI tĩnh */
  quickPrompts?: string[];
}

function MessageTextWithCitations({
  text,
  projectId,
  onCitationClick,
}: {
  text: string;
  projectId: string;
  onCitationClick?: (citation: string) => void;
}) {
  const lines = useMemo(() => text.split('\n'), [text]);

  return (
    <div className="chat-bubble__text">
      {lines.map((line, lineIdx) => {
        const segments = splitTextWithCitations(line);
        return (
          <p key={lineIdx} className="chat-bubble__paragraph">
            {segments.length === 0
              ? '\u00A0'
              : segments.map((segment, segIdx) => {
                  if (segment.type === 'citation') {
                    return (
                      <CitationLink
                        key={`${lineIdx}-${segIdx}`}
                        citation={segment.citation}
                        variant="inline"
                        projectId={projectId}
                        onClick={onCitationClick}
                      />
                    );
                  }
                  return <span key={`${lineIdx}-${segIdx}`}>{segment.text}</span>;
                })}
          </p>
        );
      })}
    </div>
  );
}

/**
 * Component khung chat hỏi đáp mã nguồn tĩnh:
 * - Ô nhập liệu & gợi ý câu hỏi
 * - Bong bóng hội thoại user / assistant
 * - Khu vực hiển thị danh sách citation bấm được
 * - Trạng thái "Không tìm thấy" khi không có ngữ cảnh phù hợp
 */
export default function ChatBox({
  projectId,
  messages,
  isLoading = false,
  onSendMessage,
  onCitationClick,
  quickPrompts = [],
}: ChatBoxProps) {
  const [draft, setDraft] = useState('');
  const [selectedPrompt, setSelectedPrompt] = useState<string | null>(null);

  const submitDraft = () => {
    const trimmed = draft.trim();
    if (!trimmed || isLoading) {
      return;
    }
    setSelectedPrompt(null);
    onSendMessage(trimmed);
    setDraft('');
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    submitDraft();
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      submitDraft();
    }
  };

  return (
    <section className="chat-box" aria-label="Khung hỏi đáp mã nguồn">
      <header className="chat-box__header">
        <div>
          <h2 className="chat-box__title">Hỏi đáp mã nguồn</h2>
          <p className="chat-box__subtitle">
            Dự án: <code>{projectId}</code>
          </p>
        </div>
        <span className="chat-box__mode-badge">UI tĩnh (chưa nối API)</span>
      </header>

      <div className="chat-box__messages" role="log" aria-live="polite">
        {messages.length === 0 ? (
          <div className="chat-box__empty">
            Chưa có tin nhắn nào. Hãy đặt câu hỏi hoặc chọn một gợi ý bên dưới.
          </div>
        ) : (
          messages.map((msg) => {
            const resolvedCitations =
              msg.role === 'assistant' && !msg.notFound
                ? msg.citations && msg.citations.length > 0
                  ? msg.citations
                  : extractCitations(msg.content)
                : [];

            return (
              <article
                key={msg.id}
                className={`chat-message chat-message--${msg.role}`}
                data-role={msg.role}
              >
                <div className="chat-message__meta">
                  <span className="chat-message__sender">
                    {msg.role === 'user' ? 'Bạn' : 'Trợ lý tài liệu'}
                  </span>
                  {msg.timestamp && (
                    <span className="chat-message__time">{msg.timestamp}</span>
                  )}
                </div>

                <div
                  className={`chat-bubble chat-bubble--${msg.role}${
                    msg.notFound ? ' is-not-found' : ''
                  }`}
                >
                  {msg.notFound ? (
                    <div className="chat-not-found" role="status">
                      <div className="chat-not-found__badge">Không tìm thấy</div>
                      <p className="chat-not-found__message">
                        {msg.content ||
                          'Không tìm thấy thông tin phù hợp trong mã nguồn hoặc tài liệu hiện có.'}
                      </p>
                      <p className="chat-not-found__hint">
                        Gợi ý: Thử hỏi về luồng đăng nhập (<code>loginHandler</code>), xác thực mật
                        khẩu (<code>verifyPassword</code>) hoặc hồ sơ người dùng (
                        <code>getUserProfile</code>).
                      </p>
                    </div>
                  ) : msg.role === 'assistant' ? (
                    <MessageTextWithCitations
                      text={msg.content}
                      projectId={projectId}
                      onCitationClick={onCitationClick}
                    />
                  ) : (
                    <p className="chat-bubble__paragraph">{msg.content}</p>
                  )}

                  {resolvedCitations.length > 0 && (
                    <div className="chat-citations" aria-label="Danh sách trích dẫn mã nguồn">
                      <span className="chat-citations__label">Trích dẫn:</span>
                      <div className="chat-citations__list">
                        {resolvedCitations.map((citation) => (
                          <CitationLink
                            key={formatCitation(
                              citation.filePath,
                              citation.startLine,
                              citation.endLine
                            )}
                            citation={citation}
                            variant="chip"
                            projectId={projectId}
                            onClick={onCitationClick}
                          />
                        ))}
                      </div>
                    </div>
                  )}
                </div>
              </article>
            );
          })
        )}

        {isLoading && (
          <div className="chat-message chat-message--assistant">
            <div className="chat-bubble chat-bubble--assistant chat-bubble--loading">
              Đang tìm kiếm ngữ cảnh và trích dẫn...
            </div>
          </div>
        )}
      </div>

      {quickPrompts.length > 0 && (
        <div className="chat-box__prompts" aria-label="Câu hỏi gợi ý">
          {quickPrompts.map((prompt) => {
            const isSelected = selectedPrompt === prompt;
            return (
              <button
                key={prompt}
                type="button"
                aria-pressed={isSelected}
                className={`chat-prompt-chip${isSelected ? ' is-selected' : ''}`}
                disabled={isLoading}
                onClick={() => {
                  setSelectedPrompt(prompt);
                  onSendMessage(prompt);
                }}
              >
                {prompt}
              </button>
            );
          })}
        </div>
      )}

      <form className="chat-box__form" onSubmit={handleSubmit}>
        <textarea
          className="chat-box__input"
          rows={2}
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={handleKeyDown}
          placeholder="Nhập câu hỏi về mã nguồn (Enter để gửi, Shift+Enter xuống dòng)..."
          aria-label="Nhập câu hỏi về mã nguồn"
          disabled={isLoading}
        />
        <button
          type="submit"
          className="chat-box__submit"
          disabled={isLoading || !draft.trim()}
        >
          Gửi
        </button>
      </form>
    </section>
  );
}
