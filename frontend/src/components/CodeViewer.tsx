import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { OpenCodeFn } from '../types/docs';

export type { OpenCodeFn };

const LINE_HEIGHT_PX = 22;
const VERTICAL_PADDING_PX = 10;
const OVERSCAN_LINES = 20;
const DEFAULT_VIEWPORT_HEIGHT = 480;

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
 * Component hiển thị mã nguồn kèm số dòng, virtual scrolling cho file lớn
 * và tô sáng / tự động cuộn căn giữa đoạn được trích dẫn.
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
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(DEFAULT_VIEWPORT_HEIGHT);

  const lines = useMemo(() => (code ? code.split(/\r?\n/) : []), [code]);
  const maxLineChars = useMemo(() => {
    let maxLen = 0;
    for (let i = 0; i < lines.length; i += 1) {
      if (lines[i].length > maxLen) {
        maxLen = lines[i].length;
      }
    }
    return maxLen;
  }, [lines]);

  const hasRange =
    typeof startLine === 'number' &&
    typeof endLine === 'number' &&
    startLine > 0 &&
    endLine >= startLine;

  const scrollToHighlightedRange = useCallback(
    (behavior: ScrollBehavior = 'smooth') => {
      const container = bodyRef.current;
      if (!container || !hasRange || lines.length === 0) {
        return;
      }
      const targetIndex = Math.min(
        Math.max(0, startLine! - baseLine),
        Math.max(0, lines.length - 1)
      );
      const rowTop = VERTICAL_PADDING_PX + targetIndex * LINE_HEIGHT_PX;
      const effectiveHeight = container.clientHeight || DEFAULT_VIEWPORT_HEIGHT;
      const targetTop = Math.max(0, rowTop - effectiveHeight / 2 + LINE_HEIGHT_PX / 2);

      if (typeof container.scrollTo === 'function') {
        container.scrollTo({
          top: targetTop,
          behavior,
        });
      } else {
        container.scrollTop = targetTop;
      }
    },
    [hasRange, lines.length, startLine, baseLine]
  );

  // Đo kích thước khung cuộn bằng ResizeObserver để tính chính xác vùng virtual scroll
  useEffect(() => {
    const container = bodyRef.current;
    if (!container) {
      return;
    }

    const measure = () => {
      if (container.clientHeight > 0) {
        setViewportHeight(container.clientHeight);
      }
    };
    measure();

    if (typeof ResizeObserver === 'undefined') {
      return;
    }
    const observer = new ResizeObserver(measure);
    observer.observe(container);
    return () => observer.disconnect();
  }, [filePath, isLoading]);

  // Cuộn mượt tới startLine (căn giữa khung nhìn) sau khi dữ liệu code đã sẵn sàng
  useEffect(() => {
    if (isLoading || lines.length === 0 || !hasRange) {
      return;
    }
    const rafId = window.requestAnimationFrame(() => {
      scrollToHighlightedRange('smooth');
    });
    return () => window.cancelAnimationFrame(rafId);
  }, [filePath, startLine, endLine, baseLine, code, isLoading, scrollKey, lines.length, hasRange, scrollToHighlightedRange]);

  const totalLines = lines.length;
  const maxLineNumber = baseLine + Math.max(0, totalLines - 1);
  const gutterDigits = Math.max(3, String(maxLineNumber).length);

  const visibleStartIndex = Math.max(
    0,
    Math.floor(Math.max(0, scrollTop - VERTICAL_PADDING_PX) / LINE_HEIGHT_PX) - OVERSCAN_LINES
  );
  const visibleCount = Math.ceil(viewportHeight / LINE_HEIGHT_PX) + OVERSCAN_LINES * 2;
  const visibleEndIndex = Math.min(totalLines, visibleStartIndex + visibleCount);
  const visibleLines = lines.slice(visibleStartIndex, visibleEndIndex);
  const totalHeight = totalLines * LINE_HEIGHT_PX;
  const offsetY = visibleStartIndex * LINE_HEIGHT_PX;

  if (!filePath && !isLoading && !error) {
    return (
      <section className="code-viewer code-viewer--empty" aria-label="Trình xem mã nguồn">
        <div className="code-viewer__empty-state">
          <strong>Chưa chọn đoạn mã nguồn</strong>
        </div>
      </section>
    );
  }

  return (
    <section className="code-viewer" aria-label={`Trình xem mã nguồn ${filePath}`}>
      <header className="code-viewer-header">
        <div className="code-viewer-file-meta">
          <span className="code-viewer-filepath" title={filePath}>
            {filePath}
          </span>
          {hasRange && (
            <span className="code-viewer-range">
              Dòng {startLine}–{endLine}
            </span>
          )}
          {totalLines > 0 && (
            <span className="code-viewer-total">{totalLines.toLocaleString('vi-VN')} dòng</span>
          )}
        </div>
        <div className="code-viewer-actions">
          {hasRange && totalLines > 0 && (
            <button
              type="button"
              className="code-viewer-jump"
              onClick={() => scrollToHighlightedRange('smooth')}
              title={`Cuộn tới dòng ${startLine}`}
            >
              Tới dòng {startLine}
            </button>
          )}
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

      <div
        ref={bodyRef}
        className="code-viewer-body"
        onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)}
      >
        {isLoading && <p className="code-viewer-status">Đang tải mã nguồn...</p>}
        {error && <p className="code-viewer-status code-viewer-status--error">{error}</p>}
        {!isLoading && source === 'mock' && fallbackReason && (
          <p className="code-viewer-status code-viewer-status--hint">{fallbackReason}</p>
        )}
        {!isLoading && !error && totalLines > 0 && (
          <div
            className="code-viewer-lines"
            style={{
              height: `${totalHeight}px`,
              minWidth: `max(100%, calc(${maxLineChars}ch + ${gutterDigits}ch + 56px))`,
            }}
          >
            <div
              className="code-viewer-viewport"
              style={{ transform: `translateY(${offsetY}px)` }}
            >
              {visibleLines.map((lineText, idx) => {
                const lineNumber = baseLine + visibleStartIndex + idx;
                const isHighlighted =
                  hasRange && lineNumber >= startLine! && lineNumber <= endLine!;
                const isStartLine = hasRange && lineNumber === startLine;
                const isEndLine = hasRange && lineNumber === endLine;

                return (
                  <div
                    key={lineNumber}
                    data-line-number={lineNumber}
                    className={`code-viewer-line${isHighlighted ? ' is-highlighted' : ''}${
                      isStartLine ? ' is-start-line' : ''
                    }${isEndLine ? ' is-end-line' : ''}`}
                  >
                    <span
                      className="code-viewer-line-number"
                      style={{ width: `calc(${gutterDigits}ch + 20px)` }}
                    >
                      {lineNumber}
                    </span>
                    <code className="code-viewer-line-text">{lineText || ' '}</code>
                  </div>
                );
              })}
            </div>
          </div>
        )}
      </div>
    </section>
  );
}
