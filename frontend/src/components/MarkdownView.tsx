import { useMemo } from 'react';
import ReactMarkdown, { defaultUrlTransform } from 'react-markdown';
import {
  enrichMarkdownWithSourceNodes,
  linkifyCitationsForMarkdown,
  parseCitationHref,
  type SourceCodeNode,
} from '../utils/parseCitation';
import CitationLink from './CitationLink';

export interface MarkdownViewProps {
  /** Nội dung Markdown của tài liệu */
  content: string;
  /** Bản đồ mã nguồn (code_map) dùng để khớp tên hàm khi markdown chưa có [file:start-end] */
  codeMap?: SourceCodeNode[];
  /** Danh sách node_id gắn với tài liệu hiện tại */
  sourceNodeIds?: string[];
  /** ID dự án để truyền khi gọi endpoint mã nguồn */
  projectId?: string;
  /** Callback tùy chọn khi người dùng bấm vào một trích dẫn [file:start-end] */
  onCitationClick?: (citation: string) => void;
}

/**
 * Component hiển thị nội dung tài liệu dạng Markdown bằng react-markdown.
 * Tự động chuyển [file_path:start-end] (và tên hàm khớp trong source_node_ids) thành link mở CodeViewer.
 */
export default function MarkdownView({
  content,
  codeMap,
  sourceNodeIds,
  projectId,
  onCitationClick,
}: MarkdownViewProps) {
  const preparedMarkdown = useMemo(() => {
    const enriched = enrichMarkdownWithSourceNodes(content, codeMap, sourceNodeIds);
    return linkifyCitationsForMarkdown(enriched);
  }, [content, codeMap, sourceNodeIds]);

  return (
    <div className="markdown-view">
      <ReactMarkdown
        urlTransform={(url) => {
          if (url.startsWith('#cite:')) {
            return url;
          }
          return defaultUrlTransform(url);
        }}
        components={{
          a: ({ href, children }) => {
            const parsed = parseCitationHref(href);
            if (parsed) {
              return (
                <CitationLink
                  citation={parsed}
                  variant="inline"
                  projectId={projectId}
                  onClick={onCitationClick}
                />
              );
            }

            return (
              <a href={href} target="_blank" rel="noreferrer">
                {children}
              </a>
            );
          },
        }}
      >
        {preparedMarkdown}
      </ReactMarkdown>
    </div>
  );
}
