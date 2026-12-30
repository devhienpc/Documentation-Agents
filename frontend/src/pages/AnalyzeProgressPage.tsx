import { useCallback, useEffect, useRef, useState } from 'react';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import {
  ApiError,
  analyzeViaBackend,
  describeError,
  fetchProjectStatus,
  type ProjectStatusResponse,
} from '../api/client';
import {
  ANALYSIS_STAGES,
  createJobFailedError,
  formatAnalysisStage,
  formatElapsedDuration,
  getAnalysisStageIndex,
  isCompletedStatus,
  isFailedStatus,
} from '../utils/analysisProgress';

const POLL_INTERVAL_MS = 2500;
const STALL_THRESHOLD_MS = 25_000;

interface ProgressLocationState {
  repoUrl?: string;
  branch?: string;
  jobId?: string;
  notice?: string;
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
 * Hỗ trợ F5 / mở lại tab: tự tải trạng thái từ Backend và tiếp tục polling.
 */
export default function AnalyzeProgressPage() {
  const { projectId } = useParams<{ projectId: string }>();
  const navigate = useNavigate();
  const location = useLocation();
  const navState = (location.state as ProgressLocationState | null) ?? null;

  const [statusData, setStatusData] = useState<ProjectStatusResponse | null>(() =>
    projectId
      ? {
          projectId,
          repoUrl: navState?.repoUrl,
          branch: navState?.branch,
          jobId: navState?.jobId,
          status: 'analyzing',
        }
      : null
  );
  const [notice, setNotice] = useState<string | null>(navState?.notice ?? null);
  const [errorObj, setErrorObj] = useState<unknown>(null);
  const [isRetrying, setIsRetrying] = useState<boolean>(false);
  const [elapsedTicker, setElapsedTicker] = useState<number>(0);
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

  // Reset bộ đếm đứng yên mỗi khi % hoặc stage thay đổi
  useEffect(() => {
    const sig = `${statusData?.progress?.percent ?? 'none'}|${statusData?.progress?.stage ?? ''}`;
    if (sig !== lastProgressSignatureRef.current) {
      lastProgressSignatureRef.current = sig;
      lastProgressChangedAtRef.current = Date.now();
      setIsStalled(false);
    }
  }, [statusData?.progress?.percent, statusData?.progress?.stage]);

  // Tải trạng thái ngay khi mở trang / F5 và polling định kỳ
  useEffect(() => {
    if (!projectId) {
      return;
    }

    let cancelled = false;
    let timerId: number | undefined;
    const controller = new AbortController();

    const pollOnce = async () => {
      try {
        const res = await fetchProjectStatus(projectId, controller.signal);
        if (cancelled) {
          return;
        }
        setStatusData((prev) => ({
          ...prev,
          ...res,
          repoUrl: res.repoUrl || prev?.repoUrl,
          branch: res.branch || prev?.branch,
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
  }, [projectId, navigate, pollTrigger]);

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
          status: res.status || 'analyzing',
          progress: res.progress,
        }));
      }
      setElapsedTicker(0);
      setPollTrigger((n) => n + 1);
    } catch (err) {
      if (err instanceof ApiError && err.kind === 'already_analyzing') {
        setNotice('Dự án hiện đang tiếp tục phân tích.');
        setPollTrigger((n) => n + 1);
      } else {
        setErrorObj(err);
      }
    } finally {
      retryGuardRef.current = false;
      setIsRetrying(false);
    }
  }, [projectId, statusData?.repoUrl, statusData?.branch, statusData?.name, navigate]);

  const progress = statusData?.progress;
  const hasPercent = typeof progress?.percent === 'number';
  const stageIndex = getAnalysisStageIndex(progress?.stage);
  const currentStageLabel = progress?.stage
    ? formatAnalysisStage(progress.stage)
    : 'Đang phân tích...';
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
                  <span>Nhánh: <code>{statusData.branch}</code></span>
                </>
              )}
              {statusData?.jobId && (
                <>
                  <span>·</span>
                  <span><code>{statusData.jobId}</code></span>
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
                  <span className="analyze-percent-badge">{progress!.percent}%</span>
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
              aria-valuenow={hasPercent ? progress!.percent : undefined}
              aria-label="Tiến trình phân tích"
            >
              {hasPercent ? (
                <div
                  className="progress-bar progress-bar--determinate"
                  style={{ width: `${progress!.percent}%` }}
                />
              ) : (
                <div className="progress-bar progress-bar--indeterminate" />
              )}
            </div>

            {progress?.message && (
              <p className="analyze-progress-message">{progress.message}</p>
            )}

            {isStalled && (
              <p className="analyze-stall-note" role="status">
                Vẫn đang xử lý...
              </p>
            )}

            <ol className="analyze-stage-list" aria-label="Các giai đoạn phân tích">
              {ANALYSIS_STAGES.map((step, idx) => {
                const isStepDone = stageIndex > idx;
                const isStepActive = stageIndex === idx;
                return (
                  <li
                    key={step.key}
                    className={`analyze-stage-item${isStepDone ? ' is-done' : ''}${isStepActive ? ' is-active' : ''}`}
                  >
                    <span className="analyze-stage-index">{idx + 1}</span>
                    <span className="analyze-stage-label">{step.label}</span>
                  </li>
                );
              })}
            </ol>

            <p className="analyze-leave-note">
              Bạn có thể rời trang, hệ thống vẫn tiếp tục phân tích.
            </p>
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
