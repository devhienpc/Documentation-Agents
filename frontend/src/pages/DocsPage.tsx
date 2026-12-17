import { startTransition, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { apiFetch } from '../api/client';
import { fetchCodeSnippet } from '../api/codeApi';
import CodeViewer from '../components/CodeViewer';
import DocTree, { type DocTreeItem } from '../components/DocTree';
import MarkdownView from '../components/MarkdownView';
import { useOptionalAnalyzeContext } from '../context/AnalyzeContext';
import {
  MOCK_LARGE_JOB_RESULT,
  buildMockJobResultForProject,
  getMockDriftAlertsForProject,
  getMockSourceCode,
} from '../data/mockDocsData';
import {
  MOCK_LIBRARY_PROJECTS,
  type LibraryProject,
} from '../data/mockLibraryData';
import {
  findDriftAlertForDoc,
  normalizeSpecs,
  type CodeMapNode,
  type DriftAlert,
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
  const locationState = location.state as {
    jobResult?: JobResultData;
    project?: LibraryProject;
  } | null;
  const navResult = locationState?.jobResult;
  const routeLibraryProject = useMemo(() => {
    if (!routeProjectId) {
      return undefined;
    }
    return (
      locationState?.project ??
      MOCK_LIBRARY_PROJECTS.find((p) => p.projectId === routeProjectId)
    );
  }, [locationState?.project, routeProjectId]);

  // /docs?demo=large: nạp bộ ~26 tài liệu mẫu để kiểm thử (không ảnh hưởng chế độ chạy thật)
  const isDemo = new URLSearchParams(location.search).get('demo') === 'large';
  const contextResult = !isDemo && !routeProjectId ? analyzeCtx?.state.result : undefined;
  const libraryFallbackData = useMemo(
    () =>
      routeLibraryProject ? buildMockJobResultForProject(routeLibraryProject) : undefined,
    [routeLibraryProject]
  );
  const initialData =
    initialDataProp ??
    navResult ??
    (isDemo ? MOCK_LARGE_JOB_RESULT : undefined) ??
    contextResult;
  const resolvedInitialData = initialData ?? libraryFallbackData;
  const [jobData, setJobData] = useState<JobResultData>(
    resolvedInitialData ?? EMPTY_JOB_RESULT
  );
  const [loadError, setLoadError] = useState<string | null>(null);
  const [selectedDocId, setSelectedDocId] = useState<string>(() => {
    const docs = (resolvedInitialData ?? EMPTY_JOB_RESULT).documents;
    if (!isDemo && !routeProjectId && analyzeCtx?.selectedDocId && docs.some((d) => d.doc_id === analyzeCtx.selectedDocId)) {
      return analyzeCtx.selectedDocId;
    }
    return docs[0]?.doc_id ?? '';
  });
  const [activeCodeTarget, setActiveCodeTarget] = useState<ActiveCodeTarget | null>(null);
  const [codeScrollKey, setCodeScrollKey] = useState<number>(0);
  const [isSidebarOpen, setIsSidebarOpen] = useState<boolean>(true);
  const [sidebarQuery, setSidebarQuery] = useState<string>('');
  const [onlyStale, setOnlyStale] = useState<boolean>(false);
  const searchInputRef = useRef<HTMLInputElement | null>(null);
  const [isFetching, setIsFetching] = useState<boolean>(!resolvedInitialData);
  const [isSwitchingDoc, setIsSwitchingDoc] = useState<boolean>(false);
  const [collapseToken, setCollapseToken] = useState<number>(0);
  const [isNodesExpanded, setIsNodesExpanded] = useState<boolean>(true);
  const [showAllSources, setShowAllSources] = useState<boolean>(false);
  const [driftAlerts, setDriftAlerts] = useState<DriftAlert[]>(() =>
    getMockDriftAlertsForProject(routeProjectId, (resolvedInitialData ?? EMPTY_JOB_RESULT).documents)
  );
  const switchTimerRef = useRef<number | undefined>(undefined);
  const analyzeCtxRef = useRef(analyzeCtx);
  analyzeCtxRef.current = analyzeCtx;
  const lastProjectScopeRef = useRef<string | null>(null);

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
    const projectScope = `${routeProjectId ?? ''}|${isDemo ? 'demo' : 'live'}`;
    const projectChanged =
      lastProjectScopeRef.current !== null && lastProjectScopeRef.current !== projectScope;
    lastProjectScopeRef.current = projectScope;
    if (projectChanged) {
      setOnlyStale(false);
    }

    if (initialData) {
      setJobData(initialData);
      setIsFetching(false);
      setLoadError(null);
      setSelectedDocId((prev) => {
        if (!projectChanged && initialData.documents.some((doc) => doc.doc_id === prev)) {
          return prev;
        }
        const ctxDocId = analyzeCtxRef.current?.selectedDocId;
        if (
          !isDemo &&
          !routeProjectId &&
          ctxDocId &&
          initialData.documents.some((doc) => doc.doc_id === ctxDocId)
        ) {
          return ctxDocId;
        }
        return initialData.documents[0]?.doc_id ?? '';
      });
      return;
    }

    let cancelled = false;
    setLoadError(null);
    if (libraryFallbackData) {
      setJobData(libraryFallbackData);
      setSelectedDocId((prev) =>
        !projectChanged && libraryFallbackData.documents.some((doc) => doc.doc_id === prev)
          ? prev
          : libraryFallbackData.documents[0]?.doc_id ?? ''
      );
      setIsFetching(false);
    } else {
      setIsFetching(true);
    }
    const docsEndpoint = routeProjectId
      ? `/api/docs?projectId=${encodeURIComponent(routeProjectId)}`
      : '/api/docs';
    apiFetch<JobResultData>(docsEndpoint)
      .then((data) => {
        if (!cancelled && data && Array.isArray(data.documents) && data.documents.length > 0) {
          setJobData(data);
          setSelectedDocId((prev) =>
            !projectChanged && data.documents.some((doc) => doc.doc_id === prev)
              ? prev
              : data.documents[0].doc_id
          );
          if (!routeProjectId) {
            analyzeCtxRef.current?.setExternalResult(data);
          }
        }
      })
      .catch((err) => {
        if (!cancelled) {
          if (libraryFallbackData) {
            setJobData(libraryFallbackData);
            setSelectedDocId((prev) =>
              !projectChanged && libraryFallbackData.documents.some((doc) => doc.doc_id === prev)
                ? prev
                : libraryFallbackData.documents[0]?.doc_id ?? ''
            );
            setLoadError(null);
            return;
          }
          setLoadError(
            `Không thể tải tài liệu từ Backend (${err instanceof Error ? err.message : 'lỗi kết nối'}). Hãy kiểm tra Backend đang chạy hoặc quay lại Trang chủ để phân tích dự án.`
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
  }, [initialData, isDemo, libraryFallbackData, routeProjectId]);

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

  const { staleDocIdSet, staleDocPathSet } = useMemo(() => {
    const idSet = new Set<string>();
    const pathSet = new Set<string>();
    for (const alert of driftAlerts) {
      if (!alert.isStale) {
        continue;
      }
      if (alert.docId) {
        idSet.add(alert.docId);
      }
      if (alert.docPath) {
        pathSet.add(alert.docPath);
      }
    }
    return { staleDocIdSet: idSet, staleDocPathSet: pathSet };
  }, [driftAlerts]);

  const staleDocCount = useMemo(
    () =>
      treeItems.filter(
        (item) => staleDocIdSet.has(item.docId) || staleDocPathSet.has(item.path)
      ).length,
    [treeItems, staleDocIdSet, staleDocPathSet]
  );

  const effectiveOnlyStale = onlyStale && staleDocCount > 0;

  const filteredTreeItems = useMemo(() => {
    return treeItems.filter((item) => {
      if (
        effectiveOnlyStale &&
        !staleDocIdSet.has(item.docId) &&
        !staleDocPathSet.has(item.path)
      ) {
        return false;
      }
      if (!normalizedQuery) {
        return true;
      }
      return (
        item.path.toLowerCase().includes(normalizedQuery) ||
        item.title.toLowerCase().includes(normalizedQuery) ||
        item.docId.toLowerCase().includes(normalizedQuery)
      );
    });
  }, [treeItems, effectiveOnlyStale, staleDocIdSet, staleDocPathSet, normalizedQuery]);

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
  }>({ code: '', baseLine: 1, isLoading: false, error: null });

  useEffect(() => {
    if (!activeCodeTarget) {
      setLoadedCode({ code: '', baseLine: 1, isLoading: false, error: null });
      return;
    }

    if (isDemo || Boolean(libraryFallbackData)) {
      setLoadedCode({
        code: getMockSourceCode(activeCodeTarget.filePath),
        baseLine: 1,
        isLoading: false,
        error: null,
      });
      return;
    }

    const controller = new AbortController();
    const projectId = String(
      routeProjectId ?? (jobData as { project_id?: number }).project_id ?? 1
    );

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
  }, [activeCodeTarget, jobData, isDemo, libraryFallbackData, routeProjectId]);

  const stableCodeMap = useMemo(() => jobData.code_map, [jobData.code_map]);

  const articleMarkdown = useMemo(
    () => (activeDoc ? stripLeadingH1(activeDoc.markdown) : ''),
    [activeDoc]
  );

  useEffect(() => {
    const fallbackAlerts = getMockDriftAlertsForProject(routeProjectId, jobData.documents);
    setDriftAlerts(fallbackAlerts);
    if (isDemo) {
      return;
    }

    let cancelled = false;
    const projectId = String(
      routeProjectId ?? (jobData as { project_id?: number }).project_id ?? 1
    );
    apiFetch<DriftAlert[] | { alerts?: DriftAlert[] }>(
      `/api/projects/${encodeURIComponent(projectId)}/drift-alerts`
    )
      .then((res) => {
        if (cancelled) {
          return;
        }
        const list = Array.isArray(res) ? res : res?.alerts;
        if (Array.isArray(list) && list.length > 0) {
          setDriftAlerts(list);
        }
      })
      .catch(() => {
        // Giữ dữ liệu mẫu theo projectId khi backend chưa bật hoặc chưa có cảnh báo
      });

    return () => {
      cancelled = true;
    };
  }, [isDemo, jobData, routeProjectId]);

  const orderedSpecs = useMemo(
    () => (activeDoc ? normalizeSpecs(activeDoc.specs) : []),
    [activeDoc]
  );

  const activeDriftAlert = useMemo(
    () => findDriftAlertForDoc(driftAlerts, activeDoc),
    [driftAlerts, activeDoc]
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

  const shortCommit = jobData.commit_sha ? jobData.commit_sha.slice(0, 7) : '';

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
              >
                {spec.value}
              </dd>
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
              <div className="sidebar-section-actions">
                {staleDocCount > 0 && (
                  <button
                    type="button"
                    className={`sidebar-stale-filter-btn${effectiveOnlyStale ? ' is-active' : ''}`}
                    onClick={() => setOnlyStale((prev) => !prev)}
                    aria-pressed={effectiveOnlyStale}
                    title={
                      effectiveOnlyStale
                        ? 'Hiện lại toàn bộ tài liệu'
                        : 'Chỉ hiện tài liệu có thể đã cũ'
                    }
                  >
                    <span className="sidebar-stale-filter-dot" aria-hidden="true" />
                    <span>Cũ ({staleDocCount})</span>
                  </button>
                )}
                <button
                  type="button"
                  className="sidebar-collapse-btn"
                  onClick={() => setCollapseToken((token) => token + 1)}
                  title="Thu gọn tất cả thư mục"
                >
                  Thu gọn
                </button>
              </div>
            </div>
            <div className="sidebar-scroll">
              <DocTree
                items={filteredTreeItems}
                selectedDocId={activeDoc?.doc_id}
                onSelect={handleSelectDoc}
                collapseAllToken={collapseToken}
                driftAlerts={driftAlerts}
                forceExpandAll={effectiveOnlyStale}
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
                {activeDriftAlert?.isStale && (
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
                        <span className="drift-alert-tag">
                          {activeDriftAlert.detectedAt
                            ? `lệch mã nguồn · ${activeDriftAlert.detectedAt}`
                            : 'lệch mã nguồn'}
                        </span>
                      </div>

                      <p className="drift-alert-body">{activeDriftAlert.reason}</p>
                    </div>

                    <div className="drift-alert-actions">
                      {activeDriftAlert.filePath &&
                        typeof activeDriftAlert.startLine === 'number' &&
                        typeof activeDriftAlert.endLine === 'number' && (
                          <button
                            type="button"
                            className="drift-alert-btn drift-alert-btn--primary"
                            onClick={() =>
                              handleOpenCode(
                                activeDriftAlert.filePath!,
                                activeDriftAlert.startLine!,
                                activeDriftAlert.endLine!
                              )
                            }
                          >
                            Xem chi tiết →
                          </button>
                        )}
                      <Link to="/drift" className="drift-alert-btn drift-alert-btn--secondary">
                        Kiểm tra Drift
                      </Link>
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
                    mermaidDiagram={activeDoc.mermaid_diagram}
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
                    Chưa có dự án nào được phân tích. Hãy vào{' '}
                    <Link to="/" style={{ color: '#2563eb', fontWeight: 600 }}>
                      Trang chủ
                    </Link>{' '}
                    để dán link GitHub và bấm Phân tích.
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
