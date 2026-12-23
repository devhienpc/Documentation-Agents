import { startTransition, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import DOMPurify from 'dompurify';
import { Link, useLocation, useParams } from 'react-router-dom';
import { apiFetch } from '../api/client';
import { fetchCodeSnippet } from '../api/codeApi';
import { fetchDriftAlerts, type DriftAlertItem } from '../api/driftApi';
import CodeViewer from '../components/CodeViewer';
import DocTree, { type DocTreeItem } from '../components/DocTree';
import MarkdownView from '../components/MarkdownView';
import { useOptionalAnalyzeContext } from '../context/AnalyzeContext';
import { useOptionalAuth } from '../context/AuthContext';
import { MOCK_LARGE_JOB_RESULT, getMockSourceCode } from '../data/mockDocsData';
import {
  normalizeJobResult,
  normalizeSpecs,
  type CodeMapNode,
  type JobResultData,
  type OpenCodeFn,
} from '../types/docs';

const EMPTY_JOB_RESULT: JobResultData = {
  job_id: '',
  status: '',
  commit_sha: '',
  code_map: [],
  documents: [],
};

export interface DocsPageProps {
  /**
   * Hàm dùng chung của Nhi để mở trình xem mã nguồn.
   * Chữ ký: openCode(file_path, start_line, end_line)
   */
  openCode?: OpenCodeFn;
  /** Dữ liệu tài liệu truyền trực tiếp (tùy chọn, dùng cho tích hợp hoặc kiểm thử) */
  initialData?: JobResultData;
}

/**
 * Kiểm tra giá trị specs có phải đường dẫn API/endpoint để hiển thị font monospace.
 */
function isApiPathValue(value: string): boolean {
  return /^(GET|POST|PUT|PATCH|DELETE)\s+\/|^\/[a-zA-Z0-9/_-]+/.test(value.trim());
}

/**
 * Bỏ dòng "# Tiêu đề" ở đầu Markdown để không lặp với tiêu đề tài liệu đã hiển thị trên đầu trang.
 */
function stripLeadingH1(markdown: string): string {
  return markdown.replace(/^\s*#\s+[^\n]*\n+/, '');
}

interface ActiveCodeTarget {
  filePath: string;
  startLine: number;
  endLine: number;
}

/**
 * Trang xem tài liệu kỹ thuật:
 */
export default function DocsPage({ openCode, initialData: initialDataProp }: DocsPageProps) {
  // Kết quả phân tích được HomePage truyền qua router state hoặc được giữ bền vững trong AnalyzeContext khi chuyển tab
  const location = useLocation();
  const { projectId: routeProjectId } = useParams<{ projectId?: string }>();
  const analyzeCtx = useOptionalAnalyzeContext();
  const auth = useOptionalAuth();
  const canManageDriftAndAnalyze = auth ? auth.hasRole('DEV', 'ADMIN') : true;
  const navResult = (location.state as { jobResult?: JobResultData } | null)?.jobResult;
  // /docs?demo=large: nạp bộ ~26 tài liệu mẫu để kiểm thử (không ảnh hưởng chế độ chạy thật)
  const isDemo = new URLSearchParams(location.search).get('demo') === 'large';
  const contextResult = !isDemo && !routeProjectId ? analyzeCtx?.state.result : undefined;
  const initialData =
    initialDataProp ?? navResult ?? (isDemo ? MOCK_LARGE_JOB_RESULT : contextResult);
  const [jobData, setJobData] = useState<JobResultData>(initialData ?? EMPTY_JOB_RESULT);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [selectedDocId, setSelectedDocId] = useState<string>(() => {
    const docs = (initialData ?? EMPTY_JOB_RESULT).documents;
    if (!isDemo && analyzeCtx?.selectedDocId && docs.some((d) => d.doc_id === analyzeCtx.selectedDocId)) {
      return analyzeCtx.selectedDocId;
    }
    return docs[0]?.doc_id ?? '';
  });
  const [activeCodeTarget, setActiveCodeTarget] = useState<ActiveCodeTarget | null>(null);
  const [codeScrollKey, setCodeScrollKey] = useState<number>(0);
  const [isSidebarOpen, setIsSidebarOpen] = useState<boolean>(true);
  const [sidebarQuery, setSidebarQuery] = useState<string>('');
  const searchInputRef = useRef<HTMLInputElement | null>(null);
  const [isFetching, setIsFetching] = useState<boolean>(!initialData);
  const [isSwitchingDoc, setIsSwitchingDoc] = useState<boolean>(false);
  const [collapseToken, setCollapseToken] = useState<number>(0);
  const [isNodesExpanded, setIsNodesExpanded] = useState<boolean>(true);
  const [showAllSources, setShowAllSources] = useState<boolean>(false);
  const [openDriftAlerts, setOpenDriftAlerts] = useState<DriftAlertItem[]>([]);
  const switchTimerRef = useRef<number | undefined>(undefined);

  useEffect(() => () => window.clearTimeout(switchTimerRef.current), []);

  /** Chọn tài liệu; ở chế độ demo mô phỏng độ trễ ~250ms để hiển thị skeleton. */
  const handleSelectDoc = useCallback(
    (docId: string) => {
      setSelectedDocId(docId);
      if (!isDemo) {
        analyzeCtx?.setSelectedDocId(docId);
      }
      setShowAllSources(false);
      if (isDemo) {
        setIsSwitchingDoc(true);
        window.clearTimeout(switchTimerRef.current);
        switchTimerRef.current = window.setTimeout(() => setIsSwitchingDoc(false), 250);
      }
    },
    [analyzeCtx, isDemo]
  );

  useEffect(() => {
    const handleKeyDown = (event: KeyboardEvent) => {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setIsSidebarOpen(true);
        requestAnimationFrame(() => {
          searchInputRef.current?.focus();
          searchInputRef.current?.select();
        });
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, []);

  useEffect(() => {
    if (navResult && !isDemo) {
      analyzeCtx?.setExternalResult(navResult);
    }
  }, [analyzeCtx, isDemo, navResult]);

  useEffect(() => {
    if (initialData) {
      setJobData(initialData);
      setIsFetching(false);
      setLoadError(null);
      setSelectedDocId((prev) => {
        if (initialData.documents.some((doc) => doc.doc_id === prev)) {
          return prev;
        }
        if (
          !isDemo &&
          analyzeCtx?.selectedDocId &&
          initialData.documents.some((doc) => doc.doc_id === analyzeCtx.selectedDocId)
        ) {
          return analyzeCtx.selectedDocId;
        }
        return initialData.documents[0]?.doc_id ?? '';
      });
      return;
    }

    const docsEndpoint = routeProjectId
      ? `/api/docs?projectId=${encodeURIComponent(routeProjectId)}`
      : '/api/docs';

    let cancelled = false;
    setLoadError(null);
    setIsFetching(true);
    apiFetch<JobResultData>(docsEndpoint)
      .then((rawData) => {
        if (!cancelled && rawData && Array.isArray(rawData.documents) && rawData.documents.length > 0) {
          const data = normalizeJobResult(rawData);
          setJobData(data);
          setSelectedDocId(data.documents[0].doc_id);
          if (!routeProjectId) {
            analyzeCtx?.setExternalResult(data);
          }
        } else if (!cancelled && rawData && (!Array.isArray(rawData.documents) || rawData.documents.length === 0)) {
          setJobData(normalizeJobResult(rawData));
          setSelectedDocId('');
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setLoadError(
            `Không thể tải tài liệu từ Backend (${err instanceof Error ? err.message : 'lỗi kết nối'}). Hãy kiểm tra Backend đang chạy hoặc quay lại Kho tài liệu.`
          );
        }
      })
      .finally(() => {
        if (!cancelled) {
          setIsFetching(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, [analyzeCtx, initialData, isDemo, routeProjectId]);

  const jobProjectId = (jobData as JobResultData & { project_id?: number; projectId?: number }).project_id
    ?? (jobData as JobResultData & { projectId?: number }).projectId;
  const effectiveProjectId = routeProjectId ?? jobProjectId ?? (jobData.documents.length > 0 ? 1 : undefined);

  useEffect(() => {
    if (isDemo || !effectiveProjectId || !canManageDriftAndAnalyze) {
      setOpenDriftAlerts([]);
      return;
    }
    const controller = new AbortController();
    fetchDriftAlerts(effectiveProjectId, 'OPEN', controller.signal)
      .then((res) => {
        if (!res.usingMock) {
          setOpenDriftAlerts(res.alerts);
        } else {
          setOpenDriftAlerts([]);
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setOpenDriftAlerts([]);
        }
      });
    return () => controller.abort();
  }, [canManageDriftAndAnalyze, effectiveProjectId, isDemo]);

  const treeItems: DocTreeItem[] = useMemo(
    () =>
      jobData.documents.map((doc) => ({
        docId: doc.doc_id,
        title: doc.title,
        path: doc.path,
      })),
    [jobData.documents]
  );

  const codeMapById = useMemo(() => {
    const map = new Map<string, CodeMapNode>();
    for (const node of jobData.code_map) {
      map.set(node.node_id, node);
    }
    return map;
  }, [jobData.code_map]);

  const activeDoc = useMemo(
    () =>
      jobData.documents.find((doc) => doc.doc_id === selectedDocId) ??
      jobData.documents[0] ??
      null,
    [jobData.documents, selectedDocId]
  );

  const activeDocDriftAlert = useMemo(() => {
    if (!activeDoc) return null;
    return openDriftAlerts.find((a) => a.docId === activeDoc.doc_id) ?? null;
  }, [activeDoc, openDriftAlerts]);

  const activeSourceNodes = useMemo(() => {
    if (!activeDoc) {
      return [];
    }
    return activeDoc.source_node_ids.map((nodeId) => ({
      nodeId,
      node: codeMapById.get(nodeId) ?? null,
    }));
  }, [activeDoc, codeMapById]);

  const normalizedQuery = sidebarQuery.trim().toLowerCase();

  const filteredTreeItems = useMemo(() => {
    if (!normalizedQuery) {
      return treeItems;
    }
    return treeItems.filter(
      (item) =>
        item.path.toLowerCase().includes(normalizedQuery) ||
        item.title.toLowerCase().includes(normalizedQuery) ||
        item.docId.toLowerCase().includes(normalizedQuery)
    );
  }, [treeItems, normalizedQuery]);

  const filteredSourceNodes = useMemo(() => {
    if (!normalizedQuery) {
      return activeSourceNodes;
    }
    return activeSourceNodes.filter(({ nodeId, node }) => {
      if (nodeId.toLowerCase().includes(normalizedQuery)) {
        return true;
      }
      if (!node) {
        return false;
      }
      const range = `${node.start_line}-${node.end_line}`;
      return (
        node.name.toLowerCase().includes(normalizedQuery) ||
        node.file_path.toLowerCase().includes(normalizedQuery) ||
        range.includes(normalizedQuery)
      );
    });
  }, [activeSourceNodes, normalizedQuery]);

  /**
   * Hàm trung tâm gọi trực tiếp callback openCode(file_path, start_line, end_line) của Nhi,
   * đồng thời cập nhật khung xem trước CodeViewer khi chạy độc lập.
   */
  const handleOpenCode: OpenCodeFn = useCallback(
    (file_path: string, start_line: number, end_line: number) => {
      startTransition(() => {
        setActiveCodeTarget({
          filePath: file_path,
          startLine: start_line,
          endLine: end_line,
        });
        setCodeScrollKey((prev) => prev + 1);
      });
      openCode?.(file_path, start_line, end_line);
    },
    [openCode]
  );

  const [loadedCode, setLoadedCode] = useState<{
    code: string;
    baseLine: number;
    isLoading: boolean;
    error: string | null;
    source?: 'api' | 'mock';
    fallbackReason?: string;
  }>({ code: '', baseLine: 1, isLoading: false, error: null });

  useEffect(() => {
    if (!activeCodeTarget) {
      setLoadedCode({ code: '', baseLine: 1, isLoading: false, error: null });
      return;
    }

    if (isDemo) {
      setLoadedCode({
        code: getMockSourceCode(activeCodeTarget.filePath),
        baseLine: 1,
        isLoading: false,
        error: null,
        source: 'mock',
      });
      return;
    }

    const controller = new AbortController();
    const projectId = String(effectiveProjectId ?? 1);

    setLoadedCode((prev) => ({ ...prev, isLoading: true, error: null }));
    fetchCodeSnippet({
      filePath: activeCodeTarget.filePath,
      startLine: activeCodeTarget.startLine,
      endLine: activeCodeTarget.endLine,
      projectId,
      signal: controller.signal,
    })
      .then((res) => {
        if (!controller.signal.aborted) {
          setLoadedCode({
            code: res.code,
            baseLine: res.baseLine,
            isLoading: false,
            error: null,
            source: res.source,
            fallbackReason: res.fallbackReason,
          });
        }
      })
      .catch((err) => {
        if (controller.signal.aborted) {
          return;
        }
        setLoadedCode({
          code: '',
          baseLine: 1,
          isLoading: false,
          error: `Không tải được file "${activeCodeTarget.filePath}" từ Backend (${err instanceof Error ? err.message : 'lỗi kết nối'}).`,
        });
      });

    return () => controller.abort();
  }, [activeCodeTarget, effectiveProjectId, isDemo]);

  const stableCodeMap = useMemo(() => jobData.code_map, [jobData.code_map]);

  const articleMarkdown = useMemo(
    () => (activeDoc ? stripLeadingH1(activeDoc.markdown) : ''),
    [activeDoc]
  );

  const orderedSpecs = useMemo(
    () => (activeDoc ? normalizeSpecs(activeDoc.specs) : []),
    [activeDoc]
  );

  const isLoadingDoc = isFetching || isSwitchingDoc;

  const hasRightRail = isLoadingDoc || Boolean(activeDoc) || Boolean(activeCodeTarget);

  const resolvedSources = useMemo(
    () =>
      activeSourceNodes
        .map(({ node }) => node)
        .filter((node): node is CodeMapNode => node !== null),
    [activeSourceNodes]
  );
  const visibleSources = showAllSources ? resolvedSources : resolvedSources.slice(0, 4);
  const hiddenSourceCount = resolvedSources.length - visibleSources.length;

  const shortCommit = jobData.commit_sha ? jobData.commit_sha.slice(0, 8) : '';

  const renderSpecsCard = (isInline: boolean) =>
    activeDoc ? (
      <section
        className={`specs-card${isInline ? ' specs-card--inline' : ''}`}
        aria-label="Đặc tả tóm tắt (Specs)"
      >
        <div className="specs-card-header">
          <h2 className="specs-card-title">ĐẶC TẢ TÓM TẮT (SPECS)</h2>
          <span className="specs-card-count">{orderedSpecs.length} mục</span>
        </div>
        {orderedSpecs.length === 0 ? (
          <p className="specs-card-empty">Tài liệu này chưa có đặc tả tóm tắt.</p>
        ) : (
        <dl className="specs-card-list">
          {orderedSpecs.map((spec, index) => (
            <div key={`${index}-${spec.key}`} className="specs-card-row">
              <dt className="specs-card-key">{spec.key}</dt>
              <dd
                className={`specs-card-value${isApiPathValue(spec.value) ? ' is-mono' : ''
                  }`}
                dangerouslySetInnerHTML={{ __html: DOMPurify.sanitize(spec.value) }}
              />
            </div>
          ))}
        </dl>
        )}
      </section>
    ) : null;

  return (
    <div className="docs-portal-page">
      <header className="docs-crumbs">
        <div className="docs-crumbs-left">
          <button
            type="button"
            className={`docs-sidebar-toggle${isSidebarOpen ? ' is-open' : ''}`}
            onClick={() => setIsSidebarOpen((prev) => !prev)}
            aria-expanded={isSidebarOpen}
            aria-controls="docs-sidebar-nav"
            title={isSidebarOpen ? 'Đóng thanh bên' : 'Mở thanh bên'}
            aria-label={isSidebarOpen ? 'Đóng thanh bên' : 'Mở thanh bên'}
          >
            <svg
              width="18"
              height="18"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="1.8"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <rect x="3" y="4" width="18" height="16" rx="4" />
              <line x1="8" y1="8" x2="8" y2="16" />
              <polyline
                className="sidebar-toggle-arrow"
                points={isSidebarOpen ? '15 9 12 12 15 15' : '12 9 15 12 12 15'}
              />
            </svg>
          </button>
          <span className="docs-crumbs-repo">
            {(jobData.repo_url ?? 'docs-portal').replace(/^https?:\/\/github\.com\//, '')}
          </span>
          {jobData.branch && <span className="docs-crumbs-sep">/ {jobData.branch}</span>}
        </div>

        <div className="docs-crumbs-right">
          <span className="docs-crumbs-meta">
            status: <span className="docs-crumbs-ok">{jobData.status}</span>
          </span>
          {shortCommit && (
            <span className="docs-crumbs-meta">commit: {shortCommit}</span>
          )}
        </div>
      </header>

      <div
        className={`docs-workspace${isSidebarOpen ? '' : ' is-sidebar-collapsed'}`}
      >
        <aside
          id="docs-sidebar-nav"
          className="docs-sidebar"
          aria-hidden={!isSidebarOpen}
        >
          <div className="sidebar-search">
            <svg
              className="sidebar-search-icon"
              width="14"
              height="14"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <circle cx="11" cy="11" r="8" />
              <line x1="21" y1="21" x2="16.65" y2="16.65" />
            </svg>
            <input
              ref={searchInputRef}
              type="text"
              className="sidebar-search-input"
              placeholder="Tìm kiếm tài liệu..."
              aria-label="Tìm kiếm tài liệu và hàm trong file"
              value={sidebarQuery}
              onChange={(event) => setSidebarQuery(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Escape' && sidebarQuery) {
                  event.preventDefault();
                  setSidebarQuery('');
                }
              }}
            />
            {sidebarQuery && (
              <button
                type="button"
                className="sidebar-search-clear"
                onClick={() => {
                  setSidebarQuery('');
                  searchInputRef.current?.focus();
                }}
                aria-label="Xóa từ khóa tìm kiếm"
                title="Xóa tìm kiếm"
              >
                ×
              </button>
            )}
          </div>

          <section className="sidebar-section sidebar-section--tree">
            <div className="sidebar-section-head">
              <h2 className="sidebar-section-title">Tài liệu</h2>
              <button
                type="button"
                className="sidebar-collapse-btn"
                onClick={() => setCollapseToken((token) => token + 1)}
                title="Thu gọn tất cả thư mục"
              >
                Thu gọn
              </button>
            </div>
            <div className="sidebar-scroll">
              <DocTree
                items={filteredTreeItems}
                selectedDocId={activeDoc?.doc_id}
                onSelect={handleSelectDoc}
                collapseAllToken={collapseToken}
                forceExpandAll={Boolean(normalizedQuery)}
              />
            </div>
          </section>

          <section className="sidebar-section sidebar-section--nodes">
            <div className="sidebar-section-head">
              <h2 className="sidebar-section-title">Hàm trong file</h2>
              <button
                type="button"
                className="sidebar-collapse-btn"
                onClick={() => setIsNodesExpanded((prev) => !prev)}
                aria-expanded={isNodesExpanded}
              >
                {isNodesExpanded ? 'Thu gọn' : 'Mở rộng'}
              </button>
            </div>
            {isNodesExpanded && (
              <div className="sidebar-scroll">
                {filteredSourceNodes.length === 0 ? (
                  <p className="source-nodes-empty">
                    {normalizedQuery
                      ? 'Không tìm thấy hàm phù hợp.'
                      : 'Tài liệu này chưa liên kết hàm mã nguồn nào.'}
                  </p>
                ) : (
                  <ul className="source-nodes-list">
                    {filteredSourceNodes.map(({ nodeId, node }) => {
                      if (!node) {
                        return (
                          <li key={nodeId} className="source-node-item is-unresolved">
                            <span className="source-node-name">{nodeId}</span>
                            <span className="source-node-meta">Chưa có trong code_map</span>
                          </li>
                        );
                      }

                      const isActiveNode =
                        activeCodeTarget?.filePath === node.file_path &&
                        activeCodeTarget?.startLine === node.start_line &&
                        activeCodeTarget?.endLine === node.end_line;

                      return (
                        <li key={node.node_id}>
                          <button
                            type="button"
                            className={`source-node-button${isActiveNode ? ' is-active' : ''}`}
                            onClick={() =>
                              handleOpenCode(
                                node.file_path,
                                node.start_line,
                                node.end_line
                              )
                            }
                          >
                            <div className="source-node-top">
                              <span className="source-node-name">{node.name}</span>
                              <span className="source-node-lines">
                                {node.start_line}-{node.end_line}
                              </span>
                            </div>
                            <div className="source-node-path">{node.file_path}</div>
                          </button>
                        </li>
                      );
                    })}
                  </ul>
                )}
              </div>
            )}
          </section>
        </aside>

        <div
          className={`docs-main-stage${hasRightRail ? ' has-right-rail' : ''}${activeCodeTarget ? ' is-viewing-code' : ''
            }`}
        >
          <section className="docs-content-area">
            {isLoadingDoc ? (
              <div className="docs-document-card docs-skeleton" aria-busy="true" aria-label="Đang tải tài liệu">
                <div className="skeleton skeleton-line skeleton-line--meta" />
                <div className="skeleton skeleton-line skeleton-line--title" />
                <div className="skeleton skeleton-line" />
                <div className="skeleton skeleton-line" />
                <div className="skeleton skeleton-line skeleton-line--short" />
                <div className="skeleton skeleton-block" />
                <div className="skeleton skeleton-line" />
                <div className="skeleton skeleton-line skeleton-line--short" />
              </div>
            ) : activeDoc ? (
              <>
                {activeDocDriftAlert && (
                  <aside
                    className="drift-alert"
                    role="alert"
                    aria-labelledby="drift-alert-heading"
                  >
                    <div className="drift-alert-main">
                      <div className="drift-alert-head">
                        <h2 id="drift-alert-heading" className="drift-alert-title">
                          Tài liệu có thể đã cũ
                        </h2>
                        <span className="drift-alert-tag">{activeDocDriftAlert.severity}</span>
                      </div>

                      <p className="drift-alert-body">
                        {activeDocDriftAlert.reason}
                        {activeDocDriftAlert.filePath && (
                          <>
                            {' '}
                            (File: <code>{activeDocDriftAlert.filePath}</code>
                            {activeDocDriftAlert.baseCommitSha && activeDocDriftAlert.headCommitSha && (
                              <>
                                , Commit: <code>{activeDocDriftAlert.baseCommitSha.slice(0, 7)}</code> →{' '}
                                <code>{activeDocDriftAlert.headCommitSha.slice(0, 7)}</code>
                              </>
                            )}
                            )
                          </>
                        )}
                      </p>
                    </div>

                    <div className="drift-alert-actions">
                      {activeDocDriftAlert.filePath && (
                        <button
                          type="button"
                          className="drift-alert-btn drift-alert-btn--primary"
                          onClick={() => {
                            const matchedNode = activeDocDriftAlert.nodeId
                              ? codeMapById.get(activeDocDriftAlert.nodeId)
                              : undefined;
                            handleOpenCode(
                              activeDocDriftAlert.filePath!,
                              matchedNode?.start_line ?? 1,
                              matchedNode?.end_line ?? 50
                            );
                          }}
                        >
                          Xem chi tiết →
                        </button>
                      )}
                      {canManageDriftAndAnalyze && (
                        <Link to="/drift" className="drift-alert-btn drift-alert-btn--secondary">
                          Kiểm tra Drift
                        </Link>
                      )}
                    </div>
                  </aside>
                )}

                <div className="docs-document-card">
                  <header className="docs-article-header">
                    <div className="docs-article-meta">
                      <nav className="docs-article-breadcrumb" aria-label="Đường dẫn tài liệu">
                        {activeDoc.path
                          .replace(/\\/g, '/')
                          .split('/')
                          .filter(Boolean)
                          .map((segment, idx, arr) => {
                            const isLast = idx === arr.length - 1;
                            return (
                              <span key={`${idx}-${segment}`} className="docs-breadcrumb-item">
                                {idx > 0 && (
                                  <span className="docs-breadcrumb-sep" aria-hidden="true">
                                    /
                                  </span>
                                )}
                                <span
                                  className={
                                    isLast
                                      ? 'docs-breadcrumb-file'
                                      : 'docs-breadcrumb-folder'
                                  }
                                >
                                  {segment}
                                </span>
                              </span>
                            );
                          })}
                      </nav>
                      <span className="docs-article-docid">{activeDoc.doc_id}</span>
                    </div>
                    <h1 className="docs-article-title">{activeDoc.title}</h1>
                  </header>

                  {resolvedSources.length > 0 && (
                    <div className="source-pills" aria-label="Node nguồn của tài liệu">
                      <span className="source-pills-label">Node nguồn</span>
                      {visibleSources.map((node) => (
                        <button
                          key={node.node_id}
                          type="button"
                          className="source-pill"
                          onClick={() =>
                            handleOpenCode(node.file_path, node.start_line, node.end_line)
                          }
                          title="Xem code"
                        >
                          {node.name} ({node.file_path}:{node.start_line}-{node.end_line})
                        </button>
                      ))}
                      {(hiddenSourceCount > 0 || showAllSources) &&
                        resolvedSources.length > 4 && (
                          <button
                            type="button"
                            className="source-pill source-pill--more"
                            onClick={() => setShowAllSources((prev) => !prev)}
                            aria-expanded={showAllSources}
                          >
                            {showAllSources ? 'Thu gọn' : `+${hiddenSourceCount} node khác`}
                          </button>
                        )}
                    </div>
                  )}

                  <MarkdownView
                    content={articleMarkdown}
                    specs={activeDoc.specs}
                    mermaidDiagram={
                      activeDoc.mermaid_diagram ?? activeDoc.mermaidDiagram ?? undefined
                    }
                    codeMap={stableCodeMap}
                    openCode={handleOpenCode}
                    hideSpecs
                  />
                </div>

                {activeCodeTarget && !isLoadingDoc && renderSpecsCard(true)}
              </>
            ) : (
              <div className="docs-empty-state">
                {loadError ? (
                  <p style={{ color: '#dc2626', fontWeight: 500 }}>{loadError}</p>
                ) : jobData.documents.length === 0 ? (
                  <p>
                    Chưa có tài liệu nào cho dự án này.{' '}
                    {canManageDriftAndAnalyze ? (
                      <>
                        Hãy vào{' '}
                        <Link to="/analyze" style={{ color: '#2563eb', fontWeight: 600 }}>
                          Phân tích dự án mới
                        </Link>{' '}
                        để dán link GitHub và bấm Phân tích.
                      </>
                    ) : (
                      <>
                        Hãy quay lại{' '}
                        <Link to="/library" style={{ color: '#2563eb', fontWeight: 600 }}>
                          Kho tài liệu
                        </Link>{' '}
                        để chọn dự án khác.
                      </>
                    )}
                  </p>
                ) : (
                  <p>Chọn một tài liệu từ cây thư mục bên trái để xem nội dung.</p>
                )}
              </div>
            )}
          </section>

          {hasRightRail && (
            <aside className="docs-right-rail" aria-label="Đặc tả và mã nguồn">
              {activeCodeTarget ? (
                <div className="docs-code-panel" aria-label="Khung xem mã nguồn">
                  <CodeViewer
                    filePath={activeCodeTarget.filePath}
                    code={loadedCode.code}
                    startLine={activeCodeTarget.startLine}
                    endLine={activeCodeTarget.endLine}
                    baseLine={loadedCode.baseLine}
                    isLoading={loadedCode.isLoading}
                    error={loadedCode.error}
                    source={loadedCode.source}
                    fallbackReason={loadedCode.fallbackReason}
                    scrollKey={codeScrollKey}
                    onClose={() => setActiveCodeTarget(null)}
                  />
                </div>
              ) : isLoadingDoc ? (
                <section className="specs-card docs-skeleton" aria-busy="true">
                  <div className="skeleton skeleton-line skeleton-line--meta" />
                  <div className="skeleton skeleton-line" />
                  <div className="skeleton skeleton-line skeleton-line--short" />
                  <div className="skeleton skeleton-line" />
                </section>
              ) : (
                renderSpecsCard(false)
              )}
            </aside>
          )}
        </div>
      </div>
    </div>
  );
}
