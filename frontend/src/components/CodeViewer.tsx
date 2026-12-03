import { useEffect, useRef } from 'react';
import type { OpenCodeFn } from '../types/docs';

export type { OpenCodeFn };

export interface CodeViewerProps {
  /** Đường dẫn file mã nguồn tương đối trong repository */
  filePath: string;
  /** Nội dung mã nguồn cần hiển thị */
  code: string;
  /** Dòng bắt đầu highlight (1-based) */
  startLine?: number;
  /** Dòng kết thúc highlight (1-based) */
  endLine?: number;
  /** Dòng bắt đầu của đoạn code (mặc định 1) */
  baseLine?: number;
  /** Trạng thái đang tải mã nguồn */
  isLoading?: boolean;
  /** Thông báo lỗi nếu tải mã nguồn thất bại */
  error?: string | null;
  /** Nguồn dữ liệu ('api' | 'mock') */
  source?: 'api' | 'mock';
  /** Lý do fallback sang mock nếu có */
  fallbackReason?: string;
  /** Khóa kích hoạt cuộn lại khi mở trích dẫn */
  scrollKey?: number;
  /** Callback đóng bảng xem mã nguồn (tùy chọn) */
  onClose?: () => void;
}

/**
 * Component hiển thị mã nguồn kèm số dòng và tô sáng đoạn được trích dẫn.
 * Sẵn sàng nối với hàm openCode(file_path, start_line, end_line) của Nhi.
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
  scrollKey,
  onClose,
}: CodeViewerProps) {
  const bodyRef = useRef<HTMLDivElement | null>(null);
  const firstHighlightedRef = useRef<HTMLDivElement | null>(null);
  const lines = code.split(/\r?\n/);

  useEffect(() => {
    const container = bodyRef.current;
    const target = firstHighlightedRef.current;
    if (!container || !target) {
      return;
    }
    const targetTop = target.offsetTop - container.clientHeight / 2 + target.clientHeight / 2;
    container.scrollTo({
      top: Math.max(0, targetTop),
      behavior: 'smooth',
    });
  }, [filePath, startLine, endLine, scrollKey]);

  const hasRange =
    typeof startLine === 'number' &&
    typeof endLine === 'number' &&
    startLine > 0 &&
    endLine >= startLine;

  return (
    <section className="code-viewer" aria-label={`Trình xem mã nguồn ${filePath}`}>
      <header className="code-viewer-header">
        <div className="code-viewer-file-meta">
          <span className="code-viewer-filepath">{filePath}</span>
          {hasRange && (
            <span className="code-viewer-range">
              Dòng {startLine} - {endLine}
            </span>
          )}
        </div>
        <div className="code-viewer-actions">
          {onClose && (
            <button
              type="button"
              className="code-viewer-close"
              onClick={onClose}
              aria-label="Đóng trình xem mã nguồn"
            >
              Đóng
            </button>
          )}
        </div>
      </header>

      <div ref={bodyRef} className="code-viewer-body">
        {isLoading && <p style={{ padding: '12px' }}>Đang tải mã nguồn...</p>}
        {error && <p style={{ padding: '12px', color: '#dc2626' }}>{error}</p>}
        {!isLoading && source === 'mock' && fallbackReason && (
          <p style={{ padding: '6px 12px', fontSize: '12px', opacity: 0.75 }}>{fallbackReason}</p>
        )}
        <div className="code-viewer-lines">
          {lines.map((lineText, idx) => {
            const lineNumber = baseLine + idx;
            const isHighlighted =
              hasRange && lineNumber >= startLine! && lineNumber <= endLine!;
            const isFirstHighlighted = hasRange && lineNumber === startLine;

            return (
              <div
                key={lineNumber}
                ref={isFirstHighlighted ? firstHighlightedRef : undefined}
                className={`code-viewer-line${isHighlighted ? ' is-highlighted' : ''}`}
              >
                <span className="code-viewer-line-number">{lineNumber}</span>
                <code className="code-viewer-line-text">{lineText || ' '}</code>
              </div>
            );
          })}
        </div>
      </div>
    </section>
  );
}
