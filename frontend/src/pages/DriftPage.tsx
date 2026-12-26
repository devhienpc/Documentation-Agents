import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError, FORBIDDEN_MESSAGE } from '../api/client';
import {
  dismissAllMinorDriftAlerts,
  dismissDriftAlert,
  fetchDriftAlerts,
  MOCK_DRIFT_ALERTS,
  refreshDriftAlert,
  type DriftAlertItem,
} from '../api/driftApi';
import { fetchLibraryProjects } from '../api/libraryApi';
import { useOptionalAuth } from '../context/AuthContext';
import type { LibraryProject } from '../data/mockLibraryData';

type AlertUpdatePhase = 'idle' | 'updating' | 'done' | 'error';

const STATUS_FILTERS = [
  { value: 'OPEN', label: 'Chưa cập nhật (OPEN)' },
  { value: 'RESOLVED', label: 'Đã cập nhật (RESOLVED)' },
  { value: 'DISMISSED', label: 'Đã bỏ qua (DISMISSED)' },
  { value: 'ALL', label: 'Tất cả' },
] as const;

const SEVERITY_FILTERS = [
  { value: 'ALL', label: 'Tất cả mức độ' },
  { value: 'MAJOR_DRIFT', label: 'Chỉ thay đổi lớn (MAJOR)' },
  { value: 'MINOR_DRIFT', label: 'Thay đổi nhỏ (MINOR)' },
] as const;

function isMajorSeverity(severity: string): boolean {
  return severity.toUpperCase() === 'MAJOR_DRIFT';
}

function formatSeverityLabel(severity: string): string {
  const upper = severity.toUpperCase();
  if (upper === 'MAJOR_DRIFT') return 'Thay đổi lớn (MAJOR)';
  if (upper === 'MINOR_DRIFT' || upper === 'MINOR') return 'Thay đổi nhỏ (MINOR)';
  return severity;
}

/**
 * Trang Cảnh báo tài liệu cũ (/drift - chỉ DEV & ADMIN):
 * Nối trực tiếp với backend POST /api/projects/{projectId}/drift-alerts/{alertId}/update,
 * quản lý đầy đủ vòng đời: Đang cập nhật... (spinner/disable) -> Kết quả -> Đóng/ẩn cảnh báo khi xong.
 */
export default function DriftPage() {
  const auth = useOptionalAuth();
  const canUpdateDrift = auth ? auth.hasRole('DEV', 'ADMIN') : true;

  const [projects, setProjects] = useState<LibraryProject[]>([]);
  const [selectedProjectId, setSelectedProjectId] = useState<string>('1');
  const [statusFilter, setStatusFilter] = useState<string>('OPEN');
  const [severityFilter, setSeverityFilter] = useState<string>('ALL');
  const [minorExpanded, setMinorExpanded] = useState<boolean>(false);
  const [isDismissingAllMinor, setIsDismissingAllMinor] = useState<boolean>(false);
  const [dismissingIds, setDismissingIds] = useState<Record<number, boolean>>({});
  const [alerts, setAlerts] = useState<DriftAlertItem[]>([]);
  const [usingMock, setUsingMock] = useState<boolean>(false);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [updateSuccessMsg, setUpdateSuccessMsg] = useState<string | null>(null);
  const [updateStateById, setUpdateStateById] = useState<Record<number, AlertUpdatePhase>>({});
  const [updateErrorById, setUpdateErrorById] = useState<Record<number, string>>({});
  const dismissTimersRef = useRef<number[]>([]);

  useEffect(() => {
    const timers = dismissTimersRef.current;
    return () => {
      timers.forEach((id) => window.clearTimeout(id));
    };
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    fetchLibraryProjects(controller.signal)
      .then((res) => {
        if (controller.signal.aborted || res.projects.length === 0) {
          return;
        }
        setProjects(res.projects);
        setSelectedProjectId((prev) =>
          res.projects.some((p) => p.projectId === prev) ? prev : res.projects[0].projectId
        );
      })
      .catch(() => {
        // Giữ projectId mặc định nếu chưa tải được danh sách
      });
    return () => controller.abort();
  }, []);

  const loadAlerts = useCallback(async (projectId: string, filter: string) => {
    setIsLoading(true);
    setLoadError(null);
    setUpdateSuccessMsg(null);
    try {
      const res = await fetchDriftAlerts(projectId, filter);
      setAlerts(res.alerts);
      setUsingMock(res.usingMock);
      setUpdateStateById({});
      setUpdateErrorById({});
    } catch (err) {
      if (err instanceof ApiError) {
        setLoadError(err.message);
      } else {
        setLoadError('Không thể tải danh sách cảnh báo tài liệu cũ.');
      }
      setAlerts([]);
    } finally {
      setIsLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadAlerts(selectedProjectId, statusFilter);
  }, [loadAlerts, selectedProjectId, statusFilter]);

  const handleLoadDemoAlerts = () => {
    setUsingMock(true);
    setLoadError(null);
    setUpdateSuccessMsg(null);
    setAlerts(MOCK_DRIFT_ALERTS);
    setUpdateStateById({});
    setUpdateErrorById({});
  };

  const handleUpdateAlert = async (alert: DriftAlertItem) => {
    if (!canUpdateDrift || updateStateById[alert.id] === 'updating') {
      return;
    }

    setUpdateSuccessMsg(null);
    setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'updating' }));
    setUpdateErrorById((prev) => {
      const next = { ...prev };
      delete next[alert.id];
      return next;
    });

    try {
      await refreshDriftAlert(alert.projectId || selectedProjectId, alert.id, usingMock);
      setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'done' }));
      setAlerts((prev) =>
        prev.map((item) =>
          item.id === alert.id ? { ...item, status: 'RESOLVED' } : item
        )
      );
      setUpdateSuccessMsg(
        `Đã cập nhật tài liệu "${alert.title}" thành công.`
      );

      // Khi đang lọc cảnh báo chưa xử lý (OPEN), hiển thị trạng thái Hoàn tất ngắn rồi đóng/ẩn cảnh báo
      if (statusFilter === 'OPEN') {
        const timerId = window.setTimeout(() => {
          setAlerts((prev) => prev.filter((item) => item.id !== alert.id));
        }, 1200);
        dismissTimersRef.current.push(timerId);
      }
    } catch (err) {
      const message =
        err instanceof ApiError && err.kind === 'forbidden'
          ? `${FORBIDDEN_MESSAGE} (HTTP 403)`
          : err instanceof ApiError
            ? err.message
            : 'Cập nhật tài liệu thất bại. Vui lòng thử lại.';
      setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'error' }));
      setUpdateErrorById((prev) => ({ ...prev, [alert.id]: message }));
    }
  };

  const handleDismissMinorAlert = async (alert: DriftAlertItem) => {
    if (!canUpdateDrift || dismissingIds[alert.id]) {
      return;
    }
    setUpdateSuccessMsg(null);
    setDismissingIds((prev) => ({ ...prev, [alert.id]: true }));
    setUpdateErrorById((prev) => {
      const next = { ...prev };
      delete next[alert.id];
      return next;
    });

    try {
      await dismissDriftAlert(alert.projectId || selectedProjectId, alert.id, usingMock);
      if (statusFilter === 'OPEN') {
        setAlerts((prev) => prev.filter((item) => item.id !== alert.id));
      } else {
        setAlerts((prev) =>
          prev.map((item) =>
            item.id === alert.id ? { ...item, status: 'DISMISSED' } : item
          )
        );
      }
      setUpdateSuccessMsg(`Đã ẩn cảnh báo thay đổi nhỏ "${alert.title}".`);
    } catch (err) {
      const message =
        err instanceof ApiError && err.kind === 'forbidden'
          ? `${FORBIDDEN_MESSAGE} (HTTP 403)`
          : err instanceof ApiError
            ? err.message
            : 'Không thể ẩn cảnh báo này. Vui lòng thử lại.';
      setUpdateErrorById((prev) => ({ ...prev, [alert.id]: message }));
    } finally {
      setDismissingIds((prev) => {
        const next = { ...prev };
        delete next[alert.id];
        return next;
      });
    }
  };

  const handleDismissAllMinor = async () => {
    if (!canUpdateDrift || isDismissingAllMinor) {
      return;
    }
    setUpdateSuccessMsg(null);
    setIsDismissingAllMinor(true);
    try {
      const count = await dismissAllMinorDriftAlerts(selectedProjectId, usingMock);
      if (statusFilter === 'OPEN') {
        setAlerts((prev) => prev.filter((item) => isMajorSeverity(item.severity)));
      } else {
        setAlerts((prev) =>
          prev.map((item) =>
            !isMajorSeverity(item.severity) && item.status.toUpperCase() === 'OPEN'
              ? { ...item, status: 'DISMISSED' }
              : item
          )
        );
      }
      setMinorExpanded(false);
      setUpdateSuccessMsg(
        count > 0
          ? `Đã đánh dấu đã xem ${count} cảnh báo thay đổi nhỏ.`
          : 'Không còn cảnh báo thay đổi nhỏ nào đang mở.'
      );
    } catch (err) {
      const message =
        err instanceof ApiError && err.kind === 'forbidden'
          ? `${FORBIDDEN_MESSAGE} (HTTP 403)`
          : err instanceof ApiError
            ? err.message
            : 'Không thể ẩn toàn bộ cảnh báo thay đổi nhỏ.';
      setLoadError(message);
    } finally {
      setIsDismissingAllMinor(false);
    }
  };

  const { majorAlerts, minorAlerts, openMinorCount } = useMemo(() => {
    const majors: DriftAlertItem[] = [];
    const minors: DriftAlertItem[] = [];
    let openMinors = 0;

    for (const item of alerts) {
      if (isMajorSeverity(item.severity)) {
        if (severityFilter === 'ALL' || severityFilter === 'MAJOR_DRIFT') {
          majors.push(item);
        }
      } else {
        if (item.status.toUpperCase() === 'OPEN') {
          openMinors += 1;
        }
        if (severityFilter === 'ALL' || severityFilter === 'MINOR_DRIFT') {
          minors.push(item);
        }
      }
    }

    return { majorAlerts: majors, minorAlerts: minors, openMinorCount: openMinors };
  }, [alerts, severityFilter]);

  const isMinorSectionOpen = severityFilter === 'MINOR_DRIFT' || minorExpanded;

  const renderAlertCard = (alert: DriftAlertItem) => {
    const phase = updateStateById[alert.id] ?? 'idle';
    const isUpdating = phase === 'updating';
    const upperStatus = alert.status.toUpperCase();
    const isDone = phase === 'done' || upperStatus === 'RESOLVED';
    const isDismissed = upperStatus === 'DISMISSED';
    const itemError = updateErrorById[alert.id];
    const isMajor = isMajorSeverity(alert.severity);
    const isDismissing = Boolean(dismissingIds[alert.id]);

    return (
      <article
        key={alert.id}
        className={`drift-card${isDone || isDismissed ? ' is-resolved' : ''}`}
      >
        <div className="drift-card-main">
          <div className="drift-card-badges">
            <span
              className={`drift-severity-badge${
                isMajor ? ' is-major' : ' is-minor'
              }`}
            >
              {formatSeverityLabel(alert.severity)}
            </span>
            <span
              className={`drift-status-badge${
                isDone ? ' is-done' : isDismissed ? ' is-dismissed' : ' is-open'
              }`}
            >
              {isDone ? 'Đã cập nhật' : isDismissed ? 'Đã bỏ qua' : alert.status}
            </span>
            {alert.docPath && (
              <code className="drift-doc-path">{alert.docPath}</code>
            )}
          </div>

          <h2 className="drift-card-title">{alert.title}</h2>
          <p className="drift-card-reason">{alert.reason}</p>

          <div className="drift-card-meta">
            {alert.filePath && (
              <span>
                File: <code>{alert.filePath}</code>
              </span>
            )}
            {alert.baseCommitSha && alert.headCommitSha && (
              <span>
                Commit: <code>{alert.baseCommitSha.slice(0, 7)}</code> →{' '}
                <code>{alert.headCommitSha.slice(0, 7)}</code>
              </span>
            )}
          </div>

          {itemError && (
            <div className="drift-item-error" role="alert">
              {itemError}
            </div>
          )}
        </div>

        <div className="drift-card-actions">
          {isDone ? (
            <div className="drift-done-pill" role="status">
              <span aria-hidden="true">✓</span>
              <span>Hoàn tất · Đã cập nhật</span>
            </div>
          ) : isDismissed ? (
            <span className="drift-dismissed-note">Đã xem · Bỏ qua</span>
          ) : !isMajor ? (
            <div className="drift-minor-card-actions">
              <span className="drift-minor-note">Không cần cập nhật</span>
              {canUpdateDrift && (
                <button
                  type="button"
                  className="drift-dismiss-btn"
                  onClick={() => void handleDismissMinorAlert(alert)}
                  disabled={isDismissing}
                >
                  {isDismissing ? 'Đang ẩn...' : 'Đã xem'}
                </button>
              )}
            </div>
          ) : canUpdateDrift ? (
            <button
              type="button"
              className={`drift-update-btn${isUpdating ? ' is-updating' : ''}`}
              onClick={() => void handleUpdateAlert(alert)}
              disabled={isUpdating}
            >
              {isUpdating && (
                <span className="status-spinner drift-btn-spinner" aria-hidden="true" />
              )}
              <span>
                {isUpdating
                  ? 'Đang cập nhật...'
                  : phase === 'error'
                    ? 'Thử lại cập nhật'
                    : 'Cập nhật'}
              </span>
            </button>
          ) : null}

          <Link
            to={`/docs/${encodeURIComponent(String(alert.projectId || selectedProjectId))}`}
            className="drift-view-doc-link"
          >
            Xem tài liệu
          </Link>
        </div>
      </article>
    );
  };

  return (
    <div className="drift-page">
      <div className="drift-container">
        <header className="drift-header">
          <div>
            <h1 className="drift-title">Cảnh báo tài liệu cũ</h1>
            <p className="drift-subtitle">
              Theo dõi các tài liệu bị sai lệch (Doc-Drift) so với commit mã nguồn mới nhất và kích
              hoạt cập nhật lại tài liệu.
              {usingMock ? ' (Đang hiển thị dữ liệu mẫu)' : ''}
            </p>
          </div>

          <div className="drift-controls">
            <label className="drift-control-field">
              <span>Dự án</span>
              <select
                value={selectedProjectId}
                onChange={(e) => setSelectedProjectId(e.target.value)}
                disabled={isLoading}
                className="drift-select"
              >
                {projects.length > 0 ? (
                  projects.map((p) => (
                    <option key={p.projectId} value={p.projectId}>
                      {p.name} (#{p.projectId})
                    </option>
                  ))
                ) : (
                  <option value={selectedProjectId}>Dự án #{selectedProjectId}</option>
                )}
              </select>
            </label>

            <label className="drift-control-field">
              <span>Trạng thái</span>
              <select
                value={statusFilter}
                onChange={(e) => setStatusFilter(e.target.value)}
                disabled={isLoading}
                className="drift-select"
              >
                {STATUS_FILTERS.map((opt) => (
                  <option key={opt.value} value={opt.value}>
                    {opt.label}
                  </option>
                ))}
              </select>
            </label>

            <label className="drift-control-field">
              <span>Mức độ</span>
              <select
                value={severityFilter}
                onChange={(e) => setSeverityFilter(e.target.value)}
                disabled={isLoading}
                className="drift-select"
              >
                {SEVERITY_FILTERS.map((opt) => (
                  <option key={opt.value} value={opt.value}>
                    {opt.label}
                  </option>
                ))}
              </select>
            </label>

            <button
              type="button"
              className="drift-refresh-btn"
              onClick={() => void loadAlerts(selectedProjectId, statusFilter)}
              disabled={isLoading}
            >
              {isLoading ? 'Đang tải...' : 'Tải lại'}
            </button>
          </div>
        </header>

        {loadError && (
          <div className="status-box status-box--error" role="alert" style={{ marginBottom: 18 }}>
            <strong className="status-box-title">Lỗi tải cảnh báo</strong>
            <p className="status-box-text">{loadError}</p>
          </div>
        )}

        {updateSuccessMsg && (
          <div className="library-feedback library-feedback--success" role="status">
            <span>{updateSuccessMsg}</span>
            <button
              type="button"
              className="library-feedback-close"
              onClick={() => setUpdateSuccessMsg(null)}
              aria-label="Đóng thông báo cập nhật thành công"
            >
              Đóng
            </button>
          </div>
        )}

        {isLoading ? (
          <div className="drift-list" aria-busy="true">
            {[1, 2].map((item) => (
              <div key={item} className="drift-card">
                <div className="skeleton skeleton-line skeleton-line--title" />
                <div className="skeleton skeleton-line" />
                <div className="skeleton skeleton-line skeleton-line--short" />
              </div>
            ))}
          </div>
        ) : majorAlerts.length === 0 && minorAlerts.length === 0 ? (
          <section className="drift-empty" aria-label="Không có cảnh báo">
            <h2 className="drift-empty-title">Không có cảnh báo tài liệu cũ nào</h2>
            <p className="drift-empty-desc">
              Tất cả tài liệu của dự án đang ở trạng thái đồng bộ với mã nguồn, hoặc chưa phát sinh
              cảnh báo mới ở bộ lọc hiện tại.
            </p>
            <div className="drift-empty-actions">
              <Link to={`/docs/${encodeURIComponent(selectedProjectId)}`} className="drift-link-btn">
                Mở tài liệu dự án
              </Link>
              <button
                type="button"
                className="drift-demo-btn"
                onClick={handleLoadDemoAlerts}
              >
                Xem dữ liệu cảnh báo mẫu
              </button>
            </div>
          </section>
        ) : (
          <div className="drift-sections">
            {severityFilter !== 'MINOR_DRIFT' && (
              <section className="drift-section" aria-label="Cảnh báo thay đổi lớn">
                <div className="drift-section-head">
                  <h2 className="drift-section-title">
                    Thay đổi lớn — Cần cập nhật
                    <span className="drift-section-count is-major">{majorAlerts.length}</span>
                  </h2>
                </div>
                {majorAlerts.length > 0 ? (
                  <div className="drift-list">{majorAlerts.map(renderAlertCard)}</div>
                ) : (
                  <p className="drift-major-clear-note">
                    Không có thay đổi lớn nào cần cập nhật ở bộ lọc hiện tại.
                  </p>
                )}
              </section>
            )}

            {minorAlerts.length > 0 && (
              <section className="drift-minor-group" aria-label="Cảnh báo thay đổi nhỏ">
                <div className="drift-minor-header">
                  <button
                    type="button"
                    className="drift-minor-toggle"
                    onClick={() => setMinorExpanded((prev) => !prev)}
                    aria-expanded={isMinorSectionOpen}
                    disabled={severityFilter === 'MINOR_DRIFT'}
                  >
                    <span className="drift-minor-chevron" aria-hidden="true">
                      {isMinorSectionOpen ? '▾' : '▸'}
                    </span>
                    <span>Thay đổi nhỏ — Không cần cập nhật</span>
                    <span className="drift-section-count is-minor">{minorAlerts.length}</span>
                  </button>

                  {canUpdateDrift && openMinorCount > 0 && (
                    <button
                      type="button"
                      className="drift-dismiss-all-btn"
                      onClick={() => void handleDismissAllMinor()}
                      disabled={isDismissingAllMinor}
                    >
                      {isDismissingAllMinor
                        ? 'Đang ẩn...'
                        : `Đã xem tất cả (${openMinorCount})`}
                    </button>
                  )}
                </div>

                {isMinorSectionOpen && (
                  <div className="drift-list drift-minor-list">
                    {minorAlerts.map(renderAlertCard)}
                  </div>
                )}
              </section>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
