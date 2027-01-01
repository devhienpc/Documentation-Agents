import { useEffect, useMemo, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { NOT_FOUND_CHAT_MESSAGE, type ProjectSummary } from '../api/chatApi';
import {
  extractCitations,
  formatCitation,
  normalizeCitation,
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
  warning?: string;
  unverifiedCitationsRemoved?: number;
  toolCallsCount?: number;
  timestamp?: string;
}

export interface ChatErrorInfo {
  message: string;
  sourceLabel?: string;
  sourceType?: 'user_network' | 'system' | 'auth';
  code?: string;
  requestId?: string;
  retryAfterSeconds?: number;
}

export interface ChatBoxProps {
  /** ID dự án đang hỏi đáp */
  projectId: string;
  /** Danh sách dự án từ backend để người dùng chọn (tùy chọn) */
  projects?: ProjectSummary[];
  /** Callback đổi dự án đang hỏi đáp */
  onProjectChange?: (projectId: string) => void;
  /** Danh sách tin nhắn trong phiên chat */
  messages: ChatMessageItem[];
  /** Nội dung ô nhập được đồng bộ từ bên ngoài để không mất khi chuyển tab (tùy chọn) */
  draftValue?: string;
  /** Callback cập nhật nội dung ô nhập (tùy chọn) */
  onDraftChange?: (draft: string) => void;
  /** Vị trí cuộn đã lưu của khung tin nhắn để khôi phục khi quay lại */
  initialScrollTop?: number;
  /** Callback lưu vị trí cuộn của khung tin nhắn */
  onScrollPositionChange?: (scrollTop: number) => void;
  /** Callback quay lại trang trước (tùy chọn) */
  onBack?: () => void;
  /** Trạng thái đang chờ phản hồi */
  isLoading?: boolean;
  /** Thông báo lỗi thân thiện (chuỗi hoặc object phân biệt nguồn lỗi) nếu gọi API thất bại */
  error?: string | ChatErrorInfo | null;
  /** Callback đóng thông báo lỗi */
  onDismissError?: () => void;
  /** Callback gửi lại câu hỏi bị lỗi gần nhất */
  onRetryLast?: () => void;
  /** Callback xóa lịch sử hội thoại hiện tại (tùy chọn) */
  onClearMessages?: () => void;
  /** Callback gửi câu hỏi mới */
  onSendMessage: (message: string) => void;
  /** Callback khi người dùng bấm vào trích dẫn [file:start-end] trong câu trả lời */
  onCitationClick?: (citation: string) => void;
  /** Danh sách gợi ý câu hỏi nhanh */
  quickPrompts?: string[];
}

function sanitizeMessageCitations(
  rawCitations: ParsedCitation[] | undefined,
  content: string
): ParsedCitation[] {
  const candidates =
    rawCitations && rawCitations.length > 0 ? rawCitations : extractCitations(content);
  const seen = new Set<string>();
  const valid: ParsedCitation[] = [];

  for (const item of candidates) {
    const normalized = normalizeCitation(item);
    if (!normalized) {
      continue;
    }
    const key = formatCitation(normalized.filePath, normalized.startLine, normalized.endLine);
    if (!seen.has(key)) {
      seen.add(key);
      valid.push(normalized);
    }
  }
  return valid;
}

/**
 * Logo đầu chú gấu đồng bộ 100% đường nét và màu sắc với BearMascot.
 */
function BearHeadLogo() {
  return (
    <svg
      width="28"
      height="24"
      viewBox="11 11 58 47"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden="true"
      style={{ flexShrink: 0 }}
    >
      {/* Tai */}
      <circle cx="22" cy="22" r="9" fill="#1e293b" />
      <circle cx="22" cy="22" r="4.5" fill="#5eead4" />
      <circle cx="58" cy="22" r="9" fill="#1e293b" />
      <circle cx="58" cy="22" r="4.5" fill="#5eead4" />

      {/* Đầu gấu */}
      <ellipse cx="40" cy="34" rx="22" ry="19" fill="#1e293b" />

      {/* Má hồng */}
      <ellipse cx="25" cy="38" rx="4.2" ry="2.6" fill="#fb7185" opacity="0.85" />
      <ellipse cx="55" cy="38" rx="4.2" ry="2.6" fill="#fb7185" opacity="0.85" />

      {/* Mắt */}
      <circle cx="31" cy="32" r="3" fill="#f8fafc" />
      <circle cx="31.8" cy="31.5" r="1.2" fill="#0f172a" />
      <circle cx="49" cy="32" r="3" fill="#f8fafc" />
      <circle cx="49.8" cy="31.5" r="1.2" fill="#0f172a" />

      {/* Mũi & miệng */}
      <ellipse cx="40" cy="37" rx="3.2" ry="2.2" fill="#0f172a" />
      <path d="M36 41 Q40 45 44 41" stroke="#cbd5e1" strokeWidth="1.8" strokeLinecap="round" />

      {/* Khăn quàng cổ xanh ngọc */}
      <path d="M24 47 Q40 53 56 47" stroke="#2dd4bf" strokeWidth="5.5" strokeLinecap="round" />
      <circle cx="40" cy="52" r="4" fill="#38bdf8" />
    </svg>
  );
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
  const lines = useMemo(() => (text || '').split(/\r?\n/), [text]);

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
 * Component khung chat hỏi đáp mã nguồn kết nối Backend API:
 * - Ô nhập liệu & gợi ý câu hỏi (vô hiệu hóa khi đang chờ phản hồi để tránh spam)
 * - Bong bóng hội thoại user / assistant với indicator "Đang trả lời..." và thông báo lỗi
 * - Chuyển các trích dẫn hợp lệ [file_path:start-end] thành CitationLink gọi openCode()
 * - Trạng thái "Không tìm thấy chức năng này trong mã nguồn dự án" khi found = false
 */
export default function ChatBox({
  projectId,
  projects = [],
  onProjectChange,
  messages,
  draftValue,
  onDraftChange,
  initialScrollTop = 0,
  onScrollPositionChange,
  onBack,
  isLoading = false,
  error = null,
  onDismissError,
  onRetryLast,
  onClearMessages,
  onSendMessage,
  onCitationClick,
  quickPrompts = [],
}: ChatBoxProps) {
  const [localDraft, setLocalDraft] = useState('');
  const draft = draftValue !== undefined ? draftValue : localDraft;
  const setDraft = onDraftChange ?? setLocalDraft;
  const [selectedPrompt, setSelectedPrompt] = useState<string | null>(null);
  const [elapsedSeconds, setElapsedSeconds] = useState<number>(0);
  const [retryCountdown, setRetryCountdown] = useState<number | null>(null);
  const messagesContainerRef = useRef<HTMLDivElement | null>(null);
  const messagesEndRef = useRef<HTMLDivElement | null>(null);
  const prevStateRef = useRef<{ projectId: string; count: number; isLoading: boolean }>({
    projectId,
    count: messages.length,
    isLoading,
  });

  const normalizedError: ChatErrorInfo | null = useMemo(() => {
    if (!error) {
      return null;
    }
    return typeof error === 'string' ? { message: error } : error;
  }, [error]);

  useEffect(() => {
    const wait = normalizedError?.retryAfterSeconds;
    if (typeof wait !== 'number' || wait <= 0) {
      setRetryCountdown(null);
      return;
    }
    setRetryCountdown(wait);
    const timer = window.setInterval(() => {
      setRetryCountdown((prev) => (prev !== null && prev > 0 ? prev - 1 : 0));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [normalizedError]);

  useEffect(() => {
    if (!isLoading) {
      setElapsedSeconds(0);
      return;
    }
    setElapsedSeconds(0);
    const timer = window.setInterval(() => {
      setElapsedSeconds((prev) => prev + 1);
    }, 1000);
    return () => window.clearInterval(timer);
  }, [isLoading]);

  // Khôi phục vị trí cuộn đã lưu khi mở lại trang Chat hoặc đổi dự án
  useEffect(() => {
    const container = messagesContainerRef.current;
    if (!container) {
      return;
    }
    const rafId = window.requestAnimationFrame(() => {
      container.scrollTop = initialScrollTop;
    });
    return () => window.cancelAnimationFrame(rafId);
  }, [projectId]); // eslint-disable-line react-hooks/exhaustive-deps

  // Chỉ tự cuộn xuống cuối khi có tin nhắn mới được thêm hoặc vừa chuyển sang trạng thái chờ
  useEffect(() => {
    const prev = prevStateRef.current;
    const isSameProject = prev.projectId === projectId;
    const hasNewMessage = isSameProject && messages.length > prev.count;
    const startedLoading = isSameProject && !prev.isLoading && isLoading;

    prevStateRef.current = { projectId, count: messages.length, isLoading };

    if (hasNewMessage || startedLoading) {
      const el = messagesEndRef.current;
      if (el && typeof el.scrollIntoView === 'function') {
        el.scrollIntoView({ behavior: 'smooth', block: 'end' });
      }
    }
  }, [projectId, messages.length, isLoading]);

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

  const activeProject = projects.find((p) => String(p.id) === projectId);

  return (
    <section className="chat-box" aria-label="Khung hỏi đáp mã nguồn">
      <header className="chat-box__header">
        <div>
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            {onBack && (
              <button
                type="button"
                className="chat-back-btn"
                onClick={onBack}
                title="Quay lại trang trước (giữ nguyên hội thoại)"
                aria-label="Quay lại trang trước"
              >
                ← Quay lại
              </button>
            )}
            <h2
              className="chat-box__title"
              style={{ display: 'inline-flex', alignItems: 'center', gap: '8px' }}
            >
              <BearHeadLogo />
              <span>Bear AI</span>
            </h2>
          </div>
          <div className="chat-box__subtitle">
            {projects.length > 0 && onProjectChange ? (
              <label className="chat-box__project-picker">
                <span>Dự án:</span>
                <select
                  value={projectId}
                  onChange={(e) => onProjectChange(e.target.value)}
                  disabled={isLoading}
                  aria-label="Chọn dự án để hỏi đáp"
                >
                  {projects.map((proj) => (
                    <option key={proj.id} value={String(proj.id)}>
                      {proj.name} (#{proj.id})
                    </option>
                  ))}
                </select>
              </label>
            ) : (
              <span>
                Dự án: <code>{activeProject?.name ?? `#${projectId}`}</code>
              </span>
            )}
          </div>
        </div>
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
          {onClearMessages && (
            <button
              type="button"
              onClick={onClearMessages}
              disabled={isLoading}
              className="chat-error-banner__btn"
              style={{ fontSize: '12px', padding: '4px 10px' }}
              title="Xóa cuộc hội thoại hiện tại của dự án này"
            >
              Xóa hội thoại
            </button>
          )}
          <span
            className={`chat-box__mode-badge${isLoading ? ' is-loading' : ''}`}
            style={{ display: 'inline-flex', alignItems: 'center', gap: '6px' }}
          >
            <span
              aria-hidden="true"
              style={{
                width: '7px',
                height: '7px',
                borderRadius: '50%',
                background: isLoading ? '#2563eb' : '#10b981',
                flexShrink: 0,
              }}
            />
            {isLoading ? 'Đang trả lời...' : 'Đang hoạt động'}
          </span>
        </div>
      </header>

      <div
        ref={messagesContainerRef}
        className="chat-box__messages"
        role="log"
        aria-live="polite"
        onScroll={(e) => onScrollPositionChange?.(e.currentTarget.scrollTop)}
      >
        {messages.length === 0 ? (
          <div className="chat-box__empty">
            Chưa có tin nhắn nào. Hãy nhập câu hỏi về mã nguồn hoặc chọn một gợi ý bên dưới.
          </div>
        ) : (
          messages.map((msg) => {
            const resolvedCitations =
              msg.role === 'assistant' && !msg.notFound
                ? sanitizeMessageCitations(msg.citations, msg.content)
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
                    <div className="chat-not-found chat-not-found--compact" role="status">
                      <span className="chat-not-found__icon" aria-hidden="true">
                        <svg
                          width="15"
                          height="15"
                          viewBox="0 0 24 24"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                          strokeLinejoin="round"
                        >
                          <circle cx="11" cy="11" r="8" />
                          <line x1="21" y1="21" x2="16.65" y2="16.65" />
                          <line x1="8" y1="11" x2="14" y2="11" />
                        </svg>
                      </span>
                      <div className="chat-not-found__body">
                        <span className="chat-not-found__message">{NOT_FOUND_CHAT_MESSAGE}</span>
                        {msg.content && msg.content.trim() !== NOT_FOUND_CHAT_MESSAGE && (
                          <span className="chat-not-found__detail">{msg.content}</span>
                        )}
                      </div>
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

                  {msg.role === 'assistant' &&
                    (Boolean(msg.warning) ||
                      (msg.unverifiedCitationsRemoved ?? 0) > 0 ||
                      resolvedCitations.some((c) => c.verified === false)) && (
                      <div className="chat-unverified-warning" role="status">
                        <span className="chat-unverified-warning__badge">
                          ⚠ Trích dẫn chưa xác minh
                        </span>
                        <p className="chat-unverified-warning__text">
                          {msg.warning ||
                            'Một số trích dẫn chưa được xác minh trong mã nguồn hiện tại. Vui lòng kiểm tra lại dòng code trước khi áp dụng.'}
                          {(msg.unverifiedCitationsRemoved ?? 0) > 0 && (
                            <span>
                              {' '}
                              ({msg.unverifiedCitationsRemoved} trích dẫn không hợp lệ đã được lọc bỏ.)
                            </span>
                          )}
                        </p>
                      </div>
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

                  {msg.role === 'assistant' &&
                    typeof msg.toolCallsCount === 'number' &&
                    msg.toolCallsCount > 0 && (
                      <div className="chat-tool-meta">
                        Đã gọi {msg.toolCallsCount} lượt công cụ tra cứu mã nguồn
                      </div>
                    )}
                </div>
              </article>
            );
          })
        )}

        {isLoading && (
          <div className="chat-message chat-message--assistant" role="status" aria-live="polite">
            <div className="chat-message__meta">
              <span className="chat-message__sender">Trợ lý tài liệu</span>
            </div>
            <div className="chat-bubble chat-bubble--assistant chat-bubble--loading chat-bubble--tool-wait">
              <span className="chat-loading-dots" aria-hidden="true">
                <span />
                <span />
                <span />
              </span>
              <div className="chat-tool-wait-body">
                <span className="chat-tool-wait-text">
                  AI đang gọi công cụ phân tích, quá trình này có thể mất vài giây...
                </span>
                {elapsedSeconds > 0 && (
                  <span className="chat-tool-wait-timer">Đã chờ {elapsedSeconds}s</span>
                )}
              </div>
            </div>
          </div>
        )}
        <div ref={messagesEndRef} />
      </div>

      {normalizedError && (
        <div
          className={`chat-error-banner${
            normalizedError.sourceType === 'user_network'
              ? ' chat-error-banner--network'
              : ' chat-error-banner--system'
          }`}
          role="alert"
        >
          <div className="chat-error-banner__body">
            {normalizedError.sourceLabel && (
              <span
                className={`chat-error-banner__source chat-error-banner__source--${
                  normalizedError.sourceType ?? 'system'
                }`}
              >
                {normalizedError.sourceLabel}
              </span>
            )}
            <div className="chat-error-banner__text">
              {normalizedError.message}
              {normalizedError.requestId &&
                !normalizedError.message.includes(normalizedError.requestId) && (
                  <span className="chat-error-banner__reqid">
                    {' '}
                    (Mã tra cứu: <code>{normalizedError.requestId}</code>)
                  </span>
                )}
            </div>
            {retryCountdown !== null && retryCountdown > 0 && (
              <div className="chat-error-banner__countdown">
                Gợi ý chờ {retryCountdown}s trước khi gửi lại...
              </div>
            )}
          </div>
          <div className="chat-error-banner__actions">
            {onRetryLast && (
              <button
                type="button"
                className="chat-error-banner__btn chat-error-banner__btn--retry"
                onClick={onRetryLast}
                disabled={isLoading}
              >
                Gửi lại
              </button>
            )}
            {onDismissError && (
              <button
                type="button"
                className="chat-error-banner__btn"
                onClick={onDismissError}
              >
                Đóng
              </button>
            )}
          </div>
        </div>
      )}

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
                  if (isLoading) {
                    return;
                  }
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
          {isLoading ? 'Đang trả lời...' : 'Gửi'}
        </button>
      </form>
    </section>
  );
}
