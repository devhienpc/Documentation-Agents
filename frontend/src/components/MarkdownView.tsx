import { Children, Fragment, memo, useMemo, type ReactNode } from 'react';
import DOMPurify from 'dompurify';
import ReactMarkdown from 'react-markdown';
import MermaidView from './MermaidView';
import {
  normalizeSpecs,
  type CodeMapNode,
  type DocumentSpecs,
  type DriftAlert,
  type OpenCodeFn,
} from '../types/docs';
import { splitTextWithCitations } from '../utils/parseCitation';

export interface MarkdownViewProps {
  /** Nội dung Markdown của tài liệu */
  content: string;
  /** Bảng thông số specs từ JSON (giữ nguyên thứ tự key gốc, không sắp xếp) */
  specs?: DocumentSpecs;
  /** Sơ đồ Mermaid tách riêng (nếu dữ liệu trả về qua trường mermaid_diagram hoặc mermaidDiagram) */
  mermaidDiagram?: string | null;
  /** Bản đồ code_map để truyền xuống MermaidView ánh xạ node_id */
  codeMap?: CodeMapNode[];
  /** Hàm mở trình xem code dùng chung openCode(file_path, start_line, end_line) */
  openCode?: OpenCodeFn;
  /** Callback tùy chọn khi người dùng bấm vào một trích dẫn [file:start-end] */
  onCitationClick?: (citation: string) => void;
  /** Ẩn bảng specs bên trong MarkdownView khi DocsPage hiển thị Specs ở cột phải riêng */
  hideSpecs?: boolean;
  /** Cảnh báo Doc-Drift tùy chọn để hiển thị đầu nội dung Markdown khi dùng độc lập */
  driftAlert?: DriftAlert | null;
}

function renderWithCitations(
  children: ReactNode,
  openCode?: OpenCodeFn,
  onCitationClick?: (citation: string) => void
): ReactNode {
  return Children.map(children, (child, idx) => {
    if (typeof child !== 'string') {
      return child;
    }

    const segments = splitTextWithCitations(child);
    if (segments.length === 0 || (segments.length === 1 && segments[0].type === 'text')) {
      return child;
    }

    return (
      <Fragment key={idx}>
        {segments.map((segment, segIdx) => {
          if (segment.type !== 'citation') {
            return <Fragment key={segIdx}>{segment.text}</Fragment>;
          }

          const parsed = segment.citation;
          return (
            <button
              key={segIdx}
              type="button"
              className="citation-chip"
              onClick={() => {
                onCitationClick?.(segment.raw);
                openCode?.(parsed.filePath, parsed.startLine, parsed.endLine);
              }}
              title={`Xem code: ${parsed.filePath} (dòng ${parsed.startLine}-${parsed.endLine})`}
            >
              {parsed.filePath}:{parsed.startLine}-{parsed.endLine}
            </button>
          );
        })}
      </Fragment>
    );
  });
}

/**
 * Component hiển thị vùng đọc Markdown (có tích hợp MermaidView)
 * và bảng Specs đặt CẠNH vùng đọc Markdown theo bố cục 2 cột.
 * Bảng Specs luôn giữ nguyên thứ tự gốc của các key trong JSON trả về.
 */
const MarkdownView = memo(function MarkdownView({
  content,
  specs,
  mermaidDiagram,
  codeMap = [],
  openCode,
  onCitationClick,
  hideSpecs = false,
  driftAlert = null,
}: MarkdownViewProps) {
  // Giữ đúng thứ tự gốc từ JSON, không sắp xếp theo bảng chữ cái
  const orderedSpecs = normalizeSpecs(specs);
  const sanitizedContent = useMemo(() => DOMPurify.sanitize(content), [content]);
  const trimmedStandaloneMermaid = mermaidDiagram?.trim() ?? '';
  const hasEmbeddedMermaid = /```mermaid\b/i.test(sanitizedContent);

  const articleNode = (
    <article className="markdown-article">
      {driftAlert?.isStale && (
        <div className="drift-alert drift-alert--inline" role="alert">
          <div className="drift-alert-main">
            <div className="drift-alert-head">
              <strong className="drift-alert-title">Tài liệu có thể đã cũ</strong>
              <span className="drift-alert-tag">lệch mã nguồn</span>
            </div>
            <p className="drift-alert-body">{driftAlert.reason}</p>
          </div>
        </div>
      )}
      <ReactMarkdown
        components={{
          p: ({ children }) => (
            <p>{renderWithCitations(children, openCode, onCitationClick)}</p>
          ),
          li: ({ children }) => (
            <li>{renderWithCitations(children, openCode, onCitationClick)}</li>
          ),
          pre: ({ children }) => {
            // Nếu bên trong pre là block mermaid, MermaidView đã tự bọc container riêng
            const childArray = Children.toArray(children);
            const first = childArray[0] as
              | { props?: { className?: string } }
              | undefined;
            if (first?.props?.className?.includes('language-mermaid')) {
              return <>{children}</>;
            }
            return <pre className="markdown-pre">{children}</pre>;
          },
          code: ({ className, children, ...rest }) => {
            const isMermaid = Boolean(className?.includes('language-mermaid'));
            if (isMermaid) {
              const diagramSource = String(children).replace(/\n$/, '');
              return (
                <MermaidView
                  diagram={diagramSource}
                  codeMap={codeMap}
                  onOpenCode={openCode}
                />
              );
            }
            return (
              <code className={className ? `markdown-code ${className}` : 'markdown-inline-code'} {...rest}>
                {children}
              </code>
            );
          },
        }}
      >
        {sanitizedContent}
      </ReactMarkdown>

      {trimmedStandaloneMermaid && !hasEmbeddedMermaid && (
        <div className="markdown-standalone-mermaid">
          <MermaidView
            diagram={trimmedStandaloneMermaid}
            codeMap={codeMap}
            onOpenCode={openCode}
          />
        </div>
      )}
    </article>
  );

  if (hideSpecs) {
    return articleNode;
  }

  return (
    <div className="markdown-specs-layout">
      {articleNode}

      <aside className="specs-panel" aria-label="Bảng đặc tả kỹ thuật (Specs)">
        <div className="specs-panel-header">
          <h2 className="specs-panel-title">Đặc tả tóm tắt (Specs)</h2>
          <span className="specs-panel-count">{orderedSpecs.length} mục</span>
        </div>

        {orderedSpecs.length === 0 ? (
          <p className="specs-empty">Tài liệu này chưa có dữ liệu specs.</p>
        ) : (
          <table className="specs-table">
            <thead>
              <tr>
                <th scope="col">Mục</th>
                <th scope="col">Nội dung</th>
              </tr>
            </thead>
            <tbody>
              {orderedSpecs.map((spec, index) => (
                <tr key={`${index}-${spec.key}`}>
                  <th scope="row" className="specs-key-cell">
                    {spec.key}
                  </th>
                  <td
                    className="specs-value-cell"
                    dangerouslySetInnerHTML={{ __html: DOMPurify.sanitize(spec.value) }}
                  />
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </aside>
    </div>
  );
});

export default MarkdownView;
