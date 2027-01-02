import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import {
  ApiError,
  analyzeViaBackend,
  describeError,
  extractAlreadyAnalyzingInfo,
  fetchProjectStatus,
  type ProjectStatusResponse,
} from '../api/client';
import type { JobProgress } from '../types/docs';
import {
  createJobFailedError,
  formatActiveStageMessage,
  formatAnalysisStage,
  formatElapsedDuration,
  isCompletedStatus,
  isFailedStatus,
  normalizeProgress,
} from '../utils/analysisProgress';

const POLL_INTERVAL_MS = 2500;
const STALL_THRESHOLD_MS = 25_000;

const DEMO_PROGRESS_STEPS: readonly JobProgress[] = [
  {
    status: 'processing',
    stage: 'parsing',
    progress_percent: 32,
    message: 'Đang phân tích cú pháp tệp server/routes/auth.js và các route liên quan...',
    elapsed_seconds: 14,
  },
  {
    status: 'processing',
    stage: 'generating_docs',
    progress_percent: 64,
    message: 'Đang sinh tài liệu kỹ thuật cho module xác thực và quản lý công việc...',
    elapsed_seconds: 28,
  },
  {
    status: 'processing',
    stage: 'indexing',
    progress_percent: 96,
    message: 'Đang lập chỉ mục',
    elapsed_seconds: 42,
  },
];

interface ProgressLocationState {
  repoUrl?: string;
  branch?: string;
  jobId?: string;
  notice?: string;
  initialProgress?: JobProgress;
}

function formatRepoLabel(url?: string, fallbackName?: string): string {
  if (url) {
    return url
      .replace(/^https?:\/\/github\.com\//, '')
      .replace(/\.git\/?$/, '')
      .replace(/\/$/, '');
  }
  return fallbackName || 'Repository';
}

/**
 * Trang theo dõi tiến trình phân tích theo URL (/analyze/:projectId).
 * Hỗ trợ nhận `initialProgress` từ 409 ALREADY_ANALYZING hoặc F5 / mở lại tab
 * qua `GET /api/projects/{project_id}/analysis`.
 */
export default function AnalyzeProgressPage() {
  const { projectId } = useParams<{ projectId: string }>();
  const navigate = useNavigate();
  const location = useLocation();
  const isDemoProgress = new URLSearchParams(location.search).get('demo') === 'progress';
  const navState = (location.state as ProgressLocationState | null) ?? null;

  const [statusData, setStatusData] = useState<ProjectStatusResponse | null>(() => {
    if (isDemoProgress) {
      const firstDemo = normalizeProgress(DEMO_PROGRESS_STEPS[0]);
      return {
        projectId: projectId || '12',
        name: 'TodoAppCloud',
        repoUrl: 'https://github.com/LeMinhSang2k5/TodoAppCloud',
        branch: 'main',
        jobId: 'job-mock-001',
        status: 'processing',
        progress: firstDemo,
      };
    }
    if (!projectId) {
      return null;
    }
    const initialProgress = normalizeProgress(navState?.initialProgress);
    return {
      projectId,
      repoUrl: navState?.repoUrl,
      branch: navState?.branch,
      jobId: navState?.jobId,
      status: initialProgress?.status || 'processing',
      progress: initialProgress,
    };
  });
  const [notice, setNotice] = useState<string | null>(() =>
    isDemoProgress
      ? 'Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.'
      : (navState?.notice ?? null)
  );
  const [errorObj, setErrorObj] = useState<unknown>(null);
  const [isRetrying, setIsRetrying] = useState<boolean>(false);
  const [elapsedTicker, setElapsedTicker] = useState<number>(
    () => navState?.initialProgress?.elapsed_seconds ?? 0
  );
  const [isStalled, setIsStalled] = useState<boolean>(false);
  const [pollTrigger, setPollTrigger] = useState<number>(0);

  const lastProgressSignatureRef = useRef<string>('');
  const lastProgressChangedAtRef = useRef<number>(Date.now());
  const retryGuardRef = useRef<boolean>(false);

  const isFailed = Boolean(errorObj) || isFailedStatus(statusData?.status);
  const isDone = isCompletedStatus(statusData?.status);
  const isRunning = !isFailed && !isDone;

  // Bộ đếm giây cục bộ & kiểm tra đứng yên quá lâu (> 25s)
  useEffect(() => {
    if (!isRunning) {
      setIsStalled(false);
      return;
    }
    lastProgressChangedAtRef.current = Date.now();
    const timer = window.setInterval(() => {
      setElapsedTicker((prev) => prev + 1);
      if (Date.now() - lastProgressChangedAtRef.current >= STALL_THRESHOLD_MS) {
        setIsStalled(true);
      }
    }, 1000);
    return () => window.clearInterval(timer);
  }, [isRunning, pollTrigger]);

  // Reset bộ đếm đứng yên mỗi khi tiến trình thực sự cập nhật
  const trackedPct =
    statusData?.progress?.progress_percent ?? statusData?.progress?.percent ?? 'none';
  const trackedStage = statusData?.progress?.stage ?? '';
  const trackedMsg = statusData?.progress?.message ?? '';
  const trackedUpdatedAt = statusData?.progress?.updated_at ?? '';

  useEffect(() => {
    const sig = `${trackedPct}|${trackedStage}|${trackedMsg}|${trackedUpdatedAt}`;
    if (sig !== lastProgressSignatureRef.current) {
      lastProgressSignatureRef.current = sig;
      lastProgressChangedAtRef.current = Date.now();
      setIsStalled(false);
    }
  }, [trackedPct, trackedStage, trackedMsg, trackedUpdatedAt]);

  // Tải trạng thái ngay khi mở trang / F5 từ GET /api/projects/{id}/analysis và polling định kỳ
  useEffect(() => {
    if (isDemoProgress) {
      let stepIdx = 0;
      const demoTimer = window.setInterval(() => {
        stepIdx = (stepIdx + 1) % DEMO_PROGRESS_STEPS.length;
        const nextProgress = normalizeProgress(DEMO_PROGRESS_STEPS[stepIdx]);
        setStatusData((prev) =>
          prev
            ? {
                ...prev,
                status: 'processing',
                progress: nextProgress,
              }
            : prev
        );
      }, 2800);
      return () => window.clearInterval(demoTimer);
    }

    if (!projectId) {
      return;
    }

    let cancelled = false;
    let timerId: number | undefined;
    const controller = new AbortController();

    const pollOnce = async () => {
      try {
        const res = await fetchProjectStatus(projectId, controller.signal, navState?.jobId);
        if (cancelled) {
          return;
        }
        setStatusData((prev) => ({
          ...prev,
          ...res,
          repoUrl: res.repoUrl || prev?.repoUrl,
          branch: res.branch || prev?.branch,
          jobId: res.jobId || prev?.jobId,
          progress: res.progress ?? prev?.progress,
        }));
        setErrorObj(null);

        if (isCompletedStatus(res.status)) {
          navigate(`/docs/${encodeURIComponent(projectId)}`, { replace: true });
          return;
        }

        if (isFailedStatus(res.status)) {
          setErrorObj(
            createJobFailedError(
              res.errorMessage,
              'Quá trình phân tích repository đã thất bại.'
            )
          );
          return;
        }

        timerId = window.setTimeout(() => {
          void pollOnce();
        }, POLL_INTERVAL_MS);
      } catch (err) {
        if (cancelled || controller.signal.aborted) {
          return;
        }
        if (err instanceof ApiError && err.kind === 'rate_limit') {
          const waitMs = Math.max(3000, (err.retryAfterSeconds ?? 30) * 1000);
          setErrorObj(err);
          timerId = window.setTimeout(() => {
            void pollOnce();
          }, waitMs);
          return;
        }
        setErrorObj(err);
      }
    };

    void pollOnce();

    return () => {
      cancelled = true;
      controller.abort();
      if (timerId !== undefined) {
        window.clearTimeout(timerId);
      }
    };
  }, [isDemoProgress, projectId, navState?.jobId, navigate, pollTrigger]);

  const handleRetry = useCallback(async () => {
    if (!projectId || retryGuardRef.current) {
      return;
    }
    retryGuardRef.current = true;
    setIsRetrying(true);
    setErrorObj(null);
    setIsStalled(false);

    try {
      const repoUrl = statusData?.repoUrl;
      const branch = statusData?.branch || 'main';
      if (repoUrl) {
        const res = await analyzeViaBackend(repoUrl, branch);
        if (isCompletedStatus(res.status)) {
          navigate(`/docs/${encodeURIComponent(String(res.project_id ?? projectId))}`, {
            replace: true,
          });
          return;
        }
        setStatusData((prev) => ({
          projectId: String(res.project_id ?? projectId),
          name: prev?.name,
          repoUrl,
          branch,
          jobId: res.job_id ?? prev?.jobId,
          status: res.status || 'processing',
          progress: normalizeProgress(res.progress) ?? prev?.progress,
        }));
      }
      setElapsedTicker(0);
      setPollTrigger((n) => n + 1);
    } catch (err) {
      const alreadyInfo = extractAlreadyAnalyzingInfo(err);
      if (alreadyInfo) {
        setNotice(alreadyInfo.message || 'Dự án hiện đang tiếp tục phân tích.');
        if (alreadyInfo.progress || alreadyInfo.jobId) {
          setStatusData((prev) =>
            prev
              ? {
                  ...prev,
                  jobId: alreadyInfo.jobId ?? prev.jobId,
                  status: alreadyInfo.progress?.status || 'processing',
                  progress: alreadyInfo.progress ?? prev.progress,
                }
              : prev
          );
        }
        setPollTrigger((n) => n + 1);
      } else {
        setErrorObj(err);
      }
    } finally {
      retryGuardRef.current = false;
      setIsRetrying(false);
    }
  }, [projectId, statusData?.repoUrl, statusData?.branch, navigate]);

  const progress = statusData?.progress;
  const rawPercent = progress?.progress_percent ?? progress?.percent;
  const hasPercent = typeof rawPercent === 'number';
  const currentStageLabel = formatAnalysisStage(progress?.stage);
  const trimmedProgressMessage = progress?.message?.trim() ?? '';
  const activeDetailText =
    trimmedProgressMessage || formatActiveStageMessage(progress?.stage);
  const elapsedSeconds = progress?.elapsed_seconds ?? elapsedTicker;
  const errorText = errorObj ? describeError(errorObj) : null;

  return (
    <div className="analyze-progress-page">
      <div className="analyze-progress-card" role="region" aria-labelledby="analyze-progress-title">
        <header className="analyze-progress-head">
          <div className="analyze-progress-head-left">
            <span className="analyze-progress-eyebrow">Theo dõi tiến trình phân tích</span>
            <h1 id="analyze-progress-title" className="analyze-progress-title">
              {formatRepoLabel(statusData?.repoUrl, statusData?.name)}
            </h1>
            <p className="analyze-progress-meta">
              <span>Dự án #{projectId}</span>
              {statusData?.branch && (
                <>
                  <span>·</span>
                  <span>
                    Nhánh: <code>{statusData.branch}</code>
                  </span>
                </>
              )}
              {statusData?.jobId && (
                <>
                  <span>·</span>
                  <span>
                    <code>{statusData.jobId}</code>
                  </span>
                </>
              )}
            </p>
          </div>
          <Link to="/library" className="analyze-back-link">
            Về Kho tài liệu
          </Link>
        </header>

        {notice && (
          <div className="analyze-notice" role="status">
            <span>{notice}</span>
            <button
              type="button"
              className="library-feedback-close"
              onClick={() => setNotice(null)}
              aria-label="Đóng thông báo"
            >
              Đóng
            </button>
          </div>
        )}

        {isRunning && (
          <div className="analyze-progress-body" role="status" aria-live="polite">
            <div className="analyze-progress-summary">
              <div className="status-title-row">
                <span className="status-spinner" aria-hidden="true" />
                <strong className="analyze-stage-current">{currentStageLabel}</strong>
              </div>
              <div className="analyze-progress-stats">
                {hasPercent && (
                  <span className="analyze-percent-badge">{rawPercent}%</span>
                )}
                <span className="analyze-elapsed">
                  Đã chạy: {formatElapsedDuration(elapsedSeconds)}
                </span>
              </div>
            </div>

            <div
              className="progress-track analyze-progress-track"
              role="progressbar"
              aria-valuemin={0}
              aria-valuemax={100}
              aria-valuenow={hasPercent ? rawPercent : undefined}
              aria-label="Tiến trình phân tích"
            >
              {hasPercent ? (
                <div
                  className="progress-bar progress-bar--determinate"
                  style={{ width: `${rawPercent}%` }}
                />
              ) : (
                <div className="progress-bar progress-bar--indeterminate" />
              )}
            </div>

            <div className="analyze-current-status-box">
              <div className="analyze-current-status-box__head">
                <span className="analyze-current-status-box__label">Giai đoạn hiện tại</span>
                <span className="analyze-current-status-box__stage">{currentStageLabel}</span>
              </div>
              <p className="analyze-current-status-box__message">{activeDetailText}</p>
            </div>

            {isStalled && (
              <p className="analyze-stall-note" role="status">
                Vẫn đang xử lý...
              </p>
            )}
          </div>
        )}

        {errorText && (
          <div className="status-box status-box--error" role="alert">
            <strong className="status-box-title">{errorText.title}</strong>
            <p className="status-box-text">{errorText.detail}</p>
            <div className="status-actions">
              <button
                type="button"
                className="status-btn status-btn--danger"
                onClick={() => void handleRetry()}
                disabled={isRetrying}
              >
                {isRetrying ? 'Đang thử lại...' : 'Thử lại'}
              </button>
              <Link to="/library" className="status-link-btn">
                Quay lại Kho tài liệu
              </Link>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
