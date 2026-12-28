import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError, FORBIDDEN_MESSAGE } from '../api/client';
import {
  dismissAllMinorDriftAlerts,
  dismissDriftAlert,
  fetchDriftAlerts,
  fetchDriftUpdateStatus,
  formatDriftErrorLabel,
  MOCK_DRIFT_ALERTS,
  refreshDriftAlert,
  type DriftAlertItem,
} from '../api/driftApi';
import { fetchLibraryProjects } from '../api/libraryApi';
import { useOptionalAuth } from '../context/AuthContext';
import type { LibraryProject } from '../data/mockLibraryData';
import type { JobProgress } from '../types/docs';

type AlertUpdatePhase = 'idle' | 'updating' | 'done' | 'error';

const UPDATE_POLL_INTERVAL_MS = 1500;
const UPDATE_POLL_MAX_WAIT_MS = 10 * 60_000;

const UPDATE_STAGE_LABELS: Record<string, string> = {
  starting: 'Đang khởi tạo cập nhật',
  waiting_group21: 'Đang chờ dịch vụ phân tích sinh lại tài liệu',
  validating: 'Đang kiểm tra cấu trúc mã nguồn & tài liệu',
  syncing_source: 'Đang đồng bộ mã nguồn từ GitHub',
  updating_snapshot: 'Đang tạo snapshot mã nguồn mới',
  updating_docs: 'Đang cập nhật nội dung tài liệu',
  indexing: 'Đang lập chỉ mục tìm kiếm Qdrant',
  finalizing: 'Đang hoàn tất và đóng cảnh báo',
  done: 'Hoàn tất cập nhật',
};

const STATUS_FILTERS = [
  { value: 'OPEN', label: 'Chưa cập nhật (OPEN)' },
  { value: 'UPDATING', label: 'Đang cập nhật (UPDATING)' },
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

function formatUpdateStageLabel(stage?: string): string {
  if (!stage) {
    return 'Đang cập nhật...';
  }
  return UPDATE_STAGE_LABELS[stage] ?? stage;
}

function sleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const timer = window.setTimeout(resolve, ms);
    signal.addEventListener(
      'abort',
      () => {
        window.clearTimeout(timer);
        reject(new ApiError('aborted', 'Đã hủy theo dõi tiến trình.'));
      },
      { once: true }
    );
  });
}

/**
 * Trang Cảnh báo tài liệu cũ (/drift - chỉ DEV & ADMIN):
 * Dùng cùng cơ chế trạng thái và tiến trình bất đồng bộ (HTTP 202 + polling update-status)
 * như luồng Phân tích: người dùng F5 giữa chừng vẫn thấy đang cập nhật;
 * nếu lỗi thì hoàn nguyên về OPEN, giữ nguyên dữ liệu cũ và hiển thị rõ mã lỗi + lý do.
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
  const [updateProgressById, setUpdateProgressById] = useState<Record<number, JobProgress>>({});
  const [updateJobIdById, setUpdateJobIdById] = useState<Record<number, string>>({});
  const [updateErrorById, setUpdateErrorById] = useState<Record<number, string>>({});
  const [updateErrorCodeById, setUpdateErrorCodeById] = useState<Record<number, string>>({});
  const dismissTimersRef = useRef<number[]>([]);
  const pollControllersRef = useRef<Map<number, AbortController>>(new Map());

  const stopAllPolling = useCallback(() => {
    pollControllersRef.current.forEach((ctrl) => ctrl.abort());
    pollControllersRef.current.clear();
  }, []);

  useEffect(() => {
    const timers = dismissTimersRef.current;
    return () => {
      timers.forEach((id) => window.clearTimeout(id));
      stopAllPolling();
    };
  }, [stopAllPolling]);

  const pollAlertUpdate = useCallback(
    async (projectId: string | number, alert: DriftAlertItem) => {
      const existing = pollControllersRef.current.get(alert.id);
      if (existing) {
        existing.abort();
      }
      const controller = new AbortController();
      pollControllersRef.current.set(alert.id, controller);
      const { signal } = controller;
      const deadline = Date.now() + UPDATE_POLL_MAX_WAIT_MS;

      try {
        for (;;) {
          const statusRes = await fetchDriftUpdateStatus(projectId, alert.id, signal);
          if (signal.aborted) {
            return;
          }

          if (statusRes.job_id) {
            setUpdateJobIdById((prev) => ({ ...prev, [alert.id]: statusRes.job_id as string }));
          }
          if (statusRes.progress) {
            setUpdateProgressById((prev) => ({ ...prev, [alert.id]: statusRes.progress as JobProgress }));
          }

          const normalized = (statusRes.status || '').toUpperCase();
          if (normalized === 'RESOLVED' || normalized === 'DONE') {
            setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'done' }));
            setUpdateErrorById((prev) => {
              const next = { ...prev };
              delete next[alert.id];
              return next;
            });
            setUpdateErrorCodeById((prev) => {
              const next = { ...prev };
              delete next[alert.id];
              return next;
            });
            setAlerts((prev) =>
              prev.map((item) =>
                item.id === alert.id
                  ? { ...item, status: 'RESOLVED', updateJobId: undefined }
                  : item
              )
            );
            setUpdateSuccessMsg(`Đã cập nhật tài liệu "${alert.title}" thành công.`);

            if (statusFilter === 'OPEN' || statusFilter === 'UPDATING') {
              const timerId = window.setTimeout(() => {
                setAlerts((prev) => prev.filter((item) => item.id !== alert.id));
              }, 1200);
              dismissTimersRef.current.push(timerId);
            }
            return;
          }

          if (normalized === 'FAILED') {
            const msg =
              statusRes.error_message ||
              statusRes.message ||
              'Cập nhật tài liệu thất bại. Cảnh báo đã được đưa về OPEN và dữ liệu cũ được giữ nguyên.';
            setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'error' }));
            setUpdateErrorById((prev) => ({ ...prev, [alert.id]: msg }));
            if (statusRes.error_code) {
              setUpdateErrorCodeById((prev) => ({
                ...prev,
                [alert.id]: statusRes.error_code as string,
              }));
            }
            setAlerts((prev) =>
              prev.map((item) =>
                item.id === alert.id
                  ? {
                      ...item,
                      status: statusRes.alert_status || 'OPEN',
                      updateJobId: undefined,
                      updateErrorCode: statusRes.error_code ?? undefined,
                      updateErrorMessage: msg,
                    }
                  : item
              )
            );
            return;
          }

          if (normalized !== 'UPDATING') {
            // Đã rời khỏi trạng thái UPDATING (ví dụ recovery đưa về OPEN)
            setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'idle' }));
            setAlerts((prev) =>
              prev.map((item) =>
                item.id === alert.id
                  ? { ...item, status: statusRes.alert_status || normalized || 'OPEN' }
                  : item
              )
            );
            return;
          }

          if (Date.now() > deadline) {
            setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'error' }));
            setUpdateErrorCodeById((prev) => ({ ...prev, [alert.id]: 'UPDATE_TIMEOUT' }));
            setUpdateErrorById((prev) => ({
              ...prev,
              [alert.id]: 'Theo dõi tiến trình cập nhật quá thời gian chờ. Bạn có thể bấm Tải lại để kiểm tra trạng thái mới nhất.',
            }));
            return;
          }

          await sleep(UPDATE_POLL_INTERVAL_MS, signal);
        }
      } catch (err) {
        if (signal.aborted) {
          return;
        }
        const message =
          err instanceof ApiError
            ? err.message
            : 'Không kiểm tra được trạng thái cập nhật. Bấm Tải lại để xem tiến trình mới nhất.';
        setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'error' }));
        setUpdateErrorById((prev) => ({ ...prev, [alert.id]: message }));
      } finally {
        if (pollControllersRef.current.get(alert.id) === controller) {
          pollControllersRef.current.delete(alert.id);
        }
      }
    },
    [statusFilter]
  );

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

  const loadAlerts = useCallback(
    async (projectId: string, filter: string) => {
      stopAllPolling();
      setIsLoading(true);
      setLoadError(null);
      setUpdateSuccessMsg(null);
      try {
        // Khi đang lọc OPEN, tải cả danh sách đầy đủ (hoặc ALL rồi lọc client) để người dùng F5 vẫn thấy cảnh báo đang UPDATING
        const backendFilter = filter === 'OPEN' ? 'ALL' : filter;
        const res = await fetchDriftAlerts(projectId, backendFilter);
        const visibleAlerts =
          filter === 'OPEN'
            ? res.alerts.filter((a) => {
                const st = a.status.toUpperCase();
                return st === 'OPEN' || st === 'UPDATING';
              })
            : res.alerts;

        setAlerts(visibleAlerts);
        setUsingMock(res.usingMock);

        const nextStates: Record<number, AlertUpdatePhase> = {};
        const nextJobIds: Record<number, string> = {};
        const nextErrors: Record<number, string> = {};
        const nextErrorCodes: Record<number, string> = {};
        const nextProgress: Record<number, JobProgress> = {};
        const activeUpdating: DriftAlertItem[] = [];

        for (const item of visibleAlerts) {
          const st = item.status.toUpperCase();
          if (st === 'UPDATING') {
            nextStates[item.id] = 'updating';
            if (item.updateJobId) {
              nextJobIds[item.id] = item.updateJobId;
            }
            nextProgress[item.id] = {
              stage: 'waiting_group21',
              percent: 20,
              message: 'Đang khôi phục tiến trình cập nhật...',
            };
            activeUpdating.push(item);
          } else if (st === 'OPEN' && item.updateErrorMessage) {
            nextStates[item.id] = 'error';
            nextErrors[item.id] = item.updateErrorMessage;
            if (item.updateErrorCode) {
              nextErrorCodes[item.id] = item.updateErrorCode;
            }
          }
        }

        setUpdateStateById(nextStates);
        setUpdateJobIdById(nextJobIds);
        setUpdateErrorById(nextErrors);
        setUpdateErrorCodeById(nextErrorCodes);
        setUpdateProgressById(nextProgress);

        if (!res.usingMock) {
          for (const updatingItem of activeUpdating) {
            void pollAlertUpdate(updatingItem.projectId || projectId, updatingItem);
          }
        }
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
    },
    [pollAlertUpdate, stopAllPolling]
  );

  useEffect(() => {
    void loadAlerts(selectedProjectId, statusFilter);
  }, [loadAlerts, selectedProjectId, statusFilter]);

  const handleLoadDemoAlerts = () => {
    stopAllPolling();
    setUsingMock(true);
    setLoadError(null);
    setUpdateSuccessMsg(null);
    setAlerts(MOCK_DRIFT_ALERTS);
    setUpdateStateById({});
    setUpdateJobIdById({});
    setUpdateProgressById({});
    setUpdateErrorById({});
    setUpdateErrorCodeById({});
  };

  const handleUpdateAlert = async (alert: DriftAlertItem) => {
    if (!canUpdateDrift || updateStateById[alert.id] === 'updating') {
      return;
    }

    setUpdateSuccessMsg(null);
    setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'updating' }));
    setUpdateProgressById((prev) => ({
      ...prev,
      [alert.id]: {
        stage: 'starting',
        percent: 5,
        message: 'Đang gửi yêu cầu cập nhật tài liệu...',
      },
    }));
    setUpdateErrorById((prev) => {
      const next = { ...prev };
      delete next[alert.id];
      return next;
    });
    setUpdateErrorCodeById((prev) => {
      const next = { ...prev };
      delete next[alert.id];
      return next;
    });

    try {
      const res = await refreshDriftAlert(alert.projectId || selectedProjectId, alert.id, usingMock);
      const normalized = (res.status || '').toUpperCase();

      if (res.job_id) {
        setUpdateJobIdById((prev) => ({ ...prev, [alert.id]: res.job_id as string }));
      }
      if (res.progress) {
        setUpdateProgressById((prev) => ({ ...prev, [alert.id]: res.progress as JobProgress }));
      }

      if (normalized === 'RESOLVED' || normalized === 'DONE') {
        setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'done' }));
        setAlerts((prev) =>
          prev.map((item) =>
            item.id === alert.id ? { ...item, status: 'RESOLVED' } : item
          )
        );
        setUpdateSuccessMsg(`Đã cập nhật tài liệu "${alert.title}" thành công.`);

        if (statusFilter === 'OPEN' || statusFilter === 'UPDATING') {
          const timerId = window.setTimeout(() => {
            setAlerts((prev) => prev.filter((item) => item.id !== alert.id));
          }, 1200);
          dismissTimersRef.current.push(timerId);
        }
        return;
      }

      setAlerts((prev) =>
        prev.map((item) =>
          item.id === alert.id
            ? { ...item, status: 'UPDATING', updateJobId: res.job_id ?? undefined }
            : item
        )
      );
      void pollAlertUpdate(alert.projectId || selectedProjectId, alert);
    } catch (err) {
      const message =
        err instanceof ApiError && err.kind === 'forbidden'
          ? `${FORBIDDEN_MESSAGE} (HTTP 403)`
          : err instanceof ApiError
            ? err.message
            : 'Cập nhật tài liệu thất bại. Cảnh báo giữ nguyên OPEN và dữ liệu cũ không đổi.';
      const code = err instanceof ApiError ? err.errorCode : undefined;
      setUpdateStateById((prev) => ({ ...prev, [alert.id]: 'error' }));
      setUpdateErrorById((prev) => ({ ...prev, [alert.id]: message }));
      if (code) {
        setUpdateErrorCodeById((prev) => ({ ...prev, [alert.id]: code }));
      }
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
    const upperStatus = alert.status.toUpperCase();
    const phase = updateStateById[alert.id] ?? (upperStatus === 'UPDATING' ? 'updating' : 'idle');
    const isUpdating = phase === 'updating' || upperStatus === 'UPDATING';
    const isDone = phase === 'done' || upperStatus === 'RESOLVED';
    const isDismissed = upperStatus === 'DISMISSED';
    const itemError = updateErrorById[alert.id];
    const itemErrorCode = updateErrorCodeById[alert.id];
    const itemErrorLabel = formatDriftErrorLabel(itemErrorCode);
    const progress = updateProgressById[alert.id];
    const activeJobId = updateJobIdById[alert.id] ?? alert.updateJobId;
    const isMajor = isMajorSeverity(alert.severity);
    const isDismissing = Boolean(dismissingIds[alert.id]);

    return (
      <article
        key={alert.id}
        className={`drift-card${isDone || isDismissed ? ' is-resolved' : ''}${isUpdating ? ' is-updating' : ''}`}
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
                isDone
                  ? ' is-done'
                  : isDismissed
                    ? ' is-dismissed'
                    : isUpdating
                      ? ' is-updating'
                      : ' is-open'
              }`}
            >
              {isDone
                ? 'Đã cập nhật'
                : isDismissed
                  ? 'Đã bỏ qua'
                  : isUpdating
                    ? 'UPDATING'
                    : alert.status}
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

          {isUpdating && (
            <div className="drift-update-progress" role="status" aria-live="polite">
              <div className="drift-update-progress-head">
                <span className="status-title-row">
                  <span className="status-spinner drift-btn-spinner" aria-hidden="true" />
                  <strong>{formatUpdateStageLabel(progress?.stage)}</strong>
                </span>
                <span className="drift-update-progress-pct">
                  {typeof progress?.percent === 'number' ? `${progress.percent}%` : ''}
                  {typeof progress?.elapsed_seconds === 'number'
                    ? ` · ${progress.elapsed_seconds}s`
                    : ''}
                </span>
              </div>
              <div className="progress-track" aria-hidden="true">
                <div
                  className="progress-bar"
                  style={{
                    width: `${Math.min(100, Math.max(5, progress?.percent ?? 15))}%`,
                    animation: typeof progress?.percent === 'number' ? 'none' : undefined,
                  }}
                />
              </div>
              <p className="drift-update-progress-msg">
                {progress?.message ?? 'Đang cập nhật tài liệu từ commit mới...'}
                {activeJobId ? (
                  <>
                    {' · '}
                    <code>job_id: {activeJobId}</code>
                  </>
                ) : null}
              </p>
            </div>
          )}

          {itemError && !isUpdating && (
            <div className="drift-item-error" role="alert">
              <div className="drift-item-error-head">
                {itemErrorCode && (
                  <code className="drift-error-code">{itemErrorCode}</code>
                )}
                {itemErrorLabel && (
                  <strong>{itemErrorLabel}</strong>
                )}
              </div>
              <p>{itemError}</p>
              <span className="drift-item-error-note">
                Cảnh báo đã được giữ ở trạng thái OPEN và tài liệu cũ không bị thay đổi.
              </span>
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
