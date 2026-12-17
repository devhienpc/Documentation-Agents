import { useCodeViewer } from '../context/CodeViewerContext';
import { openCode } from '../utils/openCode';
import { formatCitation, type ParsedCitation } from '../utils/parseCitation';

export interface CitationLinkProps {
  citation: ParsedCitation;
  variant?: 'inline' | 'chip';
  projectId?: string;
  onClick?: (citationText: string) => void;
}

/**
 * Link / chip trích dẫn dùng chung cho MarkdownView và ChatBox.
 * Khi bấm sẽ gọi hàm dùng chung openCode(file_path, start_line, end_line).
 */
export default function CitationLink({
  citation,
  variant = 'inline',
  projectId,
  onClick,
}: CitationLinkProps) {
  const { state } = useCodeViewer();
  const label = formatCitation(citation.filePath, citation.startLine, citation.endLine);

  const isUnverified = citation.verified === false;

  const isActive =
    state.isOpen &&
    state.filePath === citation.filePath &&
    state.startLine === citation.startLine &&
    state.endLine === citation.endLine;

  const handleClick = () => {
    void openCode(citation.filePath, citation.startLine, citation.endLine, { projectId });
    onClick?.(label);
  };

  return (
    <button
      type="button"
      onClick={handleClick}
      aria-pressed={isActive}
      className={`citation-link citation-link--${variant}${isActive ? ' is-active' : ''}${
        isUnverified ? ' is-unverified' : ''
      }`}
      title={
        isUnverified
          ? `Trích dẫn chưa xác minh${citation.verificationReason ? `: ${citation.verificationReason}` : ''} — ${citation.filePath} (dòng ${citation.startLine}–${citation.endLine})`
          : `Mở mã nguồn ${citation.filePath} (dòng ${citation.startLine}–${citation.endLine})`
      }
    >
      {variant === 'chip' ? (
        <>
          <span className="citation-link__file">{citation.filePath}</span>
          <span className="citation-link__lines">
            :{citation.startLine}–{citation.endLine}
          </span>
          {isUnverified && (
            <span className="citation-unverified-tag">Chưa xác minh</span>
          )}
        </>
      ) : (
        <>
          {label}
          {isUnverified && (
            <span className="citation-unverified-tag">Chưa xác minh</span>
          )}
        </>
      )}
    </button>
  );
}
