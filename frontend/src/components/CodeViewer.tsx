import { useEffect, useMemo, useRef, useState } from 'react';

export interface CodeViewerProps {
  /** Đường dẫn file mã nguồn tương đối trong repository */
  filePath: string;
  /** Nội dung mã nguồn cần hiển thị */
  code: string;
  /** Dòng bắt đầu highlight (1-based) */
  startLine?: number;
  /** Dòng kết thúc highlight (1-based) */
  endLine?: number;
  /** Số thứ tự dòng đầu tiên của chuỗi code (mặc định 1) */
  baseLine?: number;
  /** Trạng thái đang tải từ endpoint backend */
  isLoading?: boolean;
  /** Thông báo lỗi nếu tải mã nguồn thất bại */
  error?: string | null;
  /** Nguồn dữ liệu: từ endpoint thật hay mock dự phòng */
  source?: 'api' | 'mock';
  /** Lý do chuyển sang dữ liệu mock (nếu có) */
  fallbackReason?: string;
  /** Callback đóng khung xem code */
  onClose?: () => void;
  /** Mã nhận diện lần mở code để luôn cuộn lại ngay cả khi mở cùng file/dòng */
  scrollKey?: number;
}

/**
 * Component hiển thị mã nguồn kèm số dòng, tô sáng [startLine..endLine] và tự cuộn tới dòng bắt đầu.
 */
export default function CodeViewer({
  filePath,
  code,
  startLine,
  endLine,
  baseLine = 1,
  isLoading = false,
  error = null,
  source,
  fallbackReason,
  onClose,
  scrollKey,
}: CodeViewerProps) {
  const targetLineRef = useRef<HTMLDivElement | null>(null);
  const [copied, setCopied] = useState(false);

  const lines = useMemo(() => (code ? code.split(/\r?\n/) : []), [code]);

  const highlightStart = startLine ?? null;
  const highlightEnd = highlightStart !== null ? Math.max(highlightStart, endLine ?? highlightStart) : null;

  useEffect(() => {
    if (isLoading || error || highlightStart === null) {
      return;
    }

    const frameId = window.requestAnimationFrame(() => {
      targetLineRef.current?.scrollIntoView({
        behavior: 'smooth',
        block: 'center',
      });
    });

    return () => window.cancelAnimationFrame(frameId);
  }, [filePath, code, highlightStart, highlightEnd, isLoading, error, scrollKey]);

  const handleCopy = async () => {
    if (!code || !navigator.clipboard) {
      return;
    }
    try {
      await navigator.clipboard.writeText(code);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // Bỏ qua nếu trình duyệt chặn clipboard
    }
  };

  if (!filePath && !isLoading) {
    return (
      <section className="code-viewer code-viewer--empty" aria-label="Trình xem mã nguồn">
        <div className="code-viewer__empty-state">
          <strong>Trình xem mã nguồn</strong>
          <p>
            Bấm vào một trích dẫn <code>[file_path:start-end]</code> hoặc tên hàm trong tài liệu /
            hỏi đáp để mở mã nguồn và tự động cuộn tới dòng tương ứng.
          </p>
        </div>
      </section>
    );
  }

  return (
    <section className="code-viewer" aria-label={`Trình xem mã nguồn ${filePath}`}>
      <header className="code-viewer__header">
        <div className="code-viewer__title-group">
          <span className="code-viewer__filepath" title={filePath}>
            {filePath}
          </span>
          {highlightStart !== null && (
            <span className="code-viewer__line-badge">
              Dòng {highlightStart}
              {highlightEnd !== null && highlightEnd !== highlightStart ? `–${highlightEnd}` : ''}
            </span>
          )}
          {source === 'api' && (
            <span className="code-viewer__source-badge code-viewer__source-badge--api">
              API Backend
            </span>
          )}
          {source === 'mock' && (
            <span
              className="code-viewer__source-badge code-viewer__source-badge--mock"
              title={fallbackReason ? `Fallback do endpoint trả lỗi: ${fallbackReason}` : undefined}
            >
              Mock dự phòng
            </span>
          )}
        </div>

        <div className="code-viewer__actions">
          {code && (
            <button
              type="button"
              className={`btn-ghost${copied ? ' is-copied' : ''}`}
              onClick={handleCopy}
            >
              {copied ? 'Đã chép' : 'Sao chép'}
            </button>
          )}
          {onClose && (
            <button type="button" className="btn-ghost" onClick={onClose} aria-label="Đóng trình xem code">
              Đóng
            </button>
          )}
        </div>
      </header>

      {isLoading && (
        <div className="code-viewer__status">Đang tải mã nguồn từ endpoint...</div>
      )}

      {!isLoading && error && (
        <div className="code-viewer__status code-viewer__status--error" role="alert">
          {error}
        </div>
      )}

      {!isLoading && !error && lines.length > 0 && (
        <div className="code-viewer__body" role="region" aria-label="Nội dung mã nguồn">
          {lines.map((lineText, idx) => {
            const lineNumber = baseLine + idx;
            const isHighlighted =
              highlightStart !== null &&
              highlightEnd !== null &&
              lineNumber >= highlightStart &&
              lineNumber <= highlightEnd;
            const isStartLine = highlightStart !== null && lineNumber === highlightStart;

            return (
              <div
                key={lineNumber}
                ref={isStartLine ? targetLineRef : undefined}
                data-line={lineNumber}
                data-highlighted={isHighlighted ? 'true' : 'false'}
                className={`code-viewer__line${isHighlighted ? ' is-highlighted' : ''}${
                  isStartLine ? ' is-start-line' : ''
                }`}
              >
                <span className="code-viewer__gutter" aria-hidden="true">
                  {lineNumber}
                </span>
                <pre className="code-viewer__code">{lineText || ' '}</pre>
              </div>
            );
          })}
        </div>
      )}
    </section>
  );
}
