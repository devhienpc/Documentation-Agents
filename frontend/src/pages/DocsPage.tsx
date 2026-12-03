import { useMemo, useState } from 'react';
import CodeViewer from '../components/CodeViewer';
import MarkdownView from '../components/MarkdownView';
import { useCodeViewer } from '../context/CodeViewerContext';
import { DEMO_CODE_MAP, DEMO_DOCUMENTS } from '../data/staticDemoData';

/**
 * Trang xem tài liệu kỹ thuật: hiển thị danh sách tài liệu mẫu, MarkdownView
 * (có tự động khớp tên hàm trong source_node_ids) và CodeViewer khi bấm citation.
 */
export default function DocsPage() {
  const [selectedDocId, setSelectedDocId] = useState(DEMO_DOCUMENTS[0].doc_id);
  const { state: codeState, closeCode } = useCodeViewer();

  const selectedDoc = useMemo(
    () => DEMO_DOCUMENTS.find((doc) => doc.doc_id === selectedDocId) ?? DEMO_DOCUMENTS[0],
    [selectedDocId]
  );

  return (
    <div className="docs-layout">
      <aside className="docs-layout__sidebar" aria-label="Danh sách tài liệu">
        <h2 className="docs-layout__sidebar-title">Tài liệu (Mock 2.1)</h2>
        <ul className="docs-nav-list">
          {DEMO_DOCUMENTS.map((doc) => {
            const isSelected = doc.doc_id === selectedDoc.doc_id;
            return (
              <li key={doc.doc_id}>
                <button
                  type="button"
                  onClick={() => setSelectedDocId(doc.doc_id)}
                  aria-pressed={isSelected}
                  className={`docs-nav-item${isSelected ? ' is-active' : ''}`}
                >
                  <span className="docs-nav-item__title">{doc.title}</span>
                  <span className="docs-nav-item__path">{doc.path}</span>
                </button>
              </li>
            );
          })}
        </ul>
      </aside>

      <div className="split-workspace">
        <section className="split-workspace__primary docs-article" aria-label="Nội dung tài liệu">
          <div className="docs-article__meta">
            <span className="docs-article__path">{selectedDoc.path}</span>
            <div className="docs-article__specs">
              {selectedDoc.specs.map((spec) => (
                <span key={spec.key} className="docs-spec-badge">
                  {spec.key}: {spec.value}
                </span>
              ))}
            </div>
          </div>

          <MarkdownView
            content={selectedDoc.markdown}
            codeMap={DEMO_CODE_MAP}
            sourceNodeIds={selectedDoc.source_node_ids}
            projectId="demo-docs-portal"
          />
        </section>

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
    </div>
  );
}
