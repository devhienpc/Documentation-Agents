import { useEffect, useRef, useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router-dom';
import {
  describeError,
  extractAlreadyAnalyzingInfo,
} from '../api/client';
import { fetchLibraryProjects, findDuplicateLibraryProject } from '../api/libraryApi';
import { useOptionalAnalyzeContext } from '../context/AnalyzeContext';
import type { LibraryProject } from '../data/mockLibraryData';
import { useAnalyzeJob } from '../hooks/useAnalyzeJob';
import {
  formatActiveStageMessage,
  formatAnalysisStage,
  formatElapsedDuration,
} from '../utils/analysisProgress';

const DEFAULT_BRANCHES: string[] = ['main', 'master', 'develop'];

function parseOwnerRepo(url: string): { owner: string; repo: string } | null {
  const match = url.trim().match(/^https:\/\/github\.com\/([\w.-]+)\/([\w.-]+?)(?:\.git)?\/?$/);
  if (!match) {
    return null;
  }
  return { owner: match[1], repo: match[2] };
}

const SAMPLE_REPOS = [
  {
    label: 'TodoAppCloud',
    url: 'https://github.com/LeMinhSang2k5/TodoAppCloud',
    branch: 'main',
  },
] as const;

const GITHUB_URL_PATTERN = /^https:\/\/github\.com\/[\w.-]+\/[\w.-]+?(\.git)?\/?$/;

function parseGithubOwnerRepo(url: string): { owner: string; repo: string } | null {
  const match = url.trim().match(/^https:\/\/github\.com\/([\w.-]+)\/([\w.-]+?)(?:\.git)?\/?$/i);
  if (!match) {
    return null;
  }
  return { owner: match[1], repo: match[2] };
}

/**
 * Kiểm tra repository và nhánh có tồn tại trên GitHub trước khi chạy phân tích.
 * Nếu GitHub API bị giới hạn rate-limit hoặc lỗi mạng tạm thời, bỏ qua kiểm tra client để backend xử lý tiếp.
 */
async function checkGithubBranchExists(
  repoUrl: string,
  targetBranch: string
): Promise<{ ok: true } | { ok: false; message: string }> {
  const parsed = parseGithubOwnerRepo(repoUrl);
  if (!parsed) {
    return {
      ok: false,
      message: 'Link chưa đúng. Dùng dạng https://github.com/username/repository.',
    };
  }
  const { owner, repo } = parsed;
  try {
    const branchRes = await fetch(
      `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/branches/${encodeURIComponent(targetBranch)}`,
      { headers: { Accept: 'application/vnd.github+json' } }
    );
    if (branchRes.ok) {
      return { ok: true };
    }
    if (branchRes.status === 404) {
      const repoRes = await fetch(
        `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}`,
        { headers: { Accept: 'application/vnd.github+json' } }
      );
      if (repoRes.status === 404) {
        return {
          ok: false,
          message: 'Không tìm thấy repository GitHub này hoặc repository đang ở chế độ riêng tư.',
        };
      }
      return {
        ok: false,
        message: `Nhánh "${targetBranch}" không tồn tại trên repository này. Vui lòng kiểm tra lại.`,
      };
    }
    return { ok: true };
  } catch {
    return { ok: true };
  }
}

function formatRepoLabel(url?: string): string {
  if (!url) {
    return 'LeMinhSang2k5/TodoAppCloud';
  }
  return url
    .replace(/^https?:\/\/github\.com\//, '')
    .replace(/\.git\/?$/, '')
    .replace(/\/$/, '');
}

interface PendingDuplicateConfirm {
  cleanedUrl: string;
  branch: string;
  existingProject: LibraryProject;
}

/**
 * Trang Phân tích dự án mới (/analyze, chỉ DEV & ADMIN):
 * Nhập link GitHub, chọn nhánh, kiểm tra trùng lặp trong Kho trước khi chạy phân tích.
 */
export default function HomePage() {
  const navigate = useNavigate();
  const analyzeCtx = useOptionalAnalyzeContext();
  const { state, start, cancel, reset } = useAnalyzeJob();
  const [localRepoUrl, setLocalRepoUrl] = useState('');
  const [localBranch, setLocalBranch] = useState<string>('main');
  const [branches, setBranches] = useState<string[]>(DEFAULT_BRANCHES);
  const [isLoadingBranches, setIsLoadingBranches] = useState<boolean>(false);
  const [branchNotice, setBranchNotice] = useState<string | null>(null);
  const [urlError, setUrlError] = useState<string | null>(null);
  const [isCheckingDuplicate, setIsCheckingDuplicate] = useState<boolean>(false);
  const [duplicateConfirm, setDuplicateConfirm] = useState<PendingDuplicateConfirm | null>(null);
  const [elapsedTicker, setElapsedTicker] = useState<number>(0);
  const [retryCountdown, setRetryCountdown] = useState<number | null>(null);
  const submittingRef = useRef<boolean>(false);
  const lastMatchedProjectIdRef = useRef<string | undefined>(undefined);

  const repoUrl = analyzeCtx ? analyzeCtx.repoUrlInput : localRepoUrl;
  const setRepoUrl = analyzeCtx ? analyzeCtx.setRepoUrlInput : setLocalRepoUrl;
  const branch = analyzeCtx ? analyzeCtx.branchInput : localBranch;
  const setBranch = analyzeCtx ? analyzeCtx.setBranchInput : setLocalBranch;

  // Khi backend trả về projectId ở trạng thái đang phân tích -> chuyển sang trang /analyze/:projectId
  useEffect(() => {
    if (state.phase === 'processing' && state.projectId) {
      navigate(`/analyze/${encodeURIComponent(state.projectId)}`, {
        replace: true,
        state: {
          repoUrl: state.repoUrl ?? repoUrl,
          branch: state.branch ?? branch,
          jobId: state.jobId,
          initialProgress: state.progress,
        },
      });
    }
  }, [
    state.phase,
    state.projectId,
    state.repoUrl,
    state.branch,
    state.jobId,
    state.progress,
    repoUrl,
    branch,
    navigate,
  ]);

  const alreadyAnalyzingInfo =
    state.phase === 'error' ? extractAlreadyAnalyzingInfo(state.error) : null;
  const alreadyAnalyzingTargetId =
    alreadyAnalyzingInfo?.projectId ?? lastMatchedProjectIdRef.current;

  // Khi gặp lỗi 409 ALREADY_ANALYZING -> hiển thị banner tiến trình nhỏ rồi chuyển sang trang theo dõi kèm initialProgress
  useEffect(() => {
    if (!alreadyAnalyzingInfo || !alreadyAnalyzingTargetId) {
      return;
    }
    const timer = window.setTimeout(() => {
      const nextState = {
        repoUrl: state.repoUrl ?? repoUrl,
        branch: state.branch ?? branch,
        jobId: alreadyAnalyzingInfo.jobId,
        notice:
          alreadyAnalyzingInfo.message ||
          'Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.',
        initialProgress: alreadyAnalyzingInfo.progress,
      };
      reset();
      navigate(`/analyze/${encodeURIComponent(alreadyAnalyzingTargetId)}`, {
        replace: true,
        state: nextState,
      });
    }, 900);
    return () => window.clearTimeout(timer);
  }, [
    alreadyAnalyzingInfo,
    alreadyAnalyzingTargetId,
    state.repoUrl,
    state.branch,
    repoUrl,
    branch,
    navigate,
    reset,
  ]);

  useEffect(() => {
    const parsed = parseOwnerRepo(repoUrl);
    if (!parsed) {
      setBranches(DEFAULT_BRANCHES);
      setBranchNotice(null);
      setIsLoadingBranches(false);
      return;
    }

    const controller = new AbortController();
    const timer = setTimeout(async () => {
      setIsLoadingBranches(true);
      setBranchNotice(null);
      try {
        const res = await fetch(
          `https://api.github.com/repos/${encodeURIComponent(parsed.owner)}/${encodeURIComponent(parsed.repo)}/branches?per_page=100`,
          { signal: controller.signal }
        );
        if (!res.ok) {
          throw new Error(`HTTP ${res.status}`);
        }
        const data = (await res.json()) as Array<{ name?: string }>;
        const names = data
          .map((b) => (typeof b.name === 'string' ? b.name.trim() : ''))
          .filter(Boolean);
        if (names.length > 0) {
          setBranches(names);
          setBranch(
            names.includes(branch)
              ? branch
              : names.includes('main')
                ? 'main'
                : names.includes('master')
                  ? 'master'
                  : names[0]
          );
          setBranchNotice(null);
        } else {
          setBranches(DEFAULT_BRANCHES);
        }
      } catch (err) {
        if (controller.signal.aborted) {
          return;
        }
        setBranches(DEFAULT_BRANCHES);
        setBranchNotice('Không tải được danh sách nhánh từ GitHub, đang dùng danh sách mặc định.');
      } finally {
        if (!controller.signal.aborted) {
          setIsLoadingBranches(false);
        }
      }
    }, 500);

    return () => {
      clearTimeout(timer);
      controller.abort();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [repoUrl]);

  const isProcessing = state.phase === 'processing';
  const isAlreadyAnalyzingRedirecting = Boolean(alreadyAnalyzingInfo && alreadyAnalyzingTargetId);
  const isBusy = isProcessing || isCheckingDuplicate || isAlreadyAnalyzingRedirecting;

  useEffect(() => {
    if (!isProcessing) {
      setElapsedTicker(0);
      return;
    }
    const timer = window.setInterval(() => {
      setElapsedTicker((prev) => prev + 1);
    }, 1000);
    return () => window.clearInterval(timer);
  }, [isProcessing]);

  const errorText =
    state.phase === 'error' && !alreadyAnalyzingInfo ? describeError(state.error) : null;

  useEffect(() => {
    if (errorText?.retryAfterSeconds == null) {
      setRetryCountdown(null);
      return;
    }
    setRetryCountdown(errorText.retryAfterSeconds);
    const timer = window.setInterval(() => {
      setRetryCountdown((prev) => (prev !== null && prev > 0 ? prev - 1 : 0));
    }, 1000);
    return () => window.clearInterval(timer);
  }, [errorText?.retryAfterSeconds]);

  const submit = async (event?: FormEvent) => {
    event?.preventDefault();
    if (isBusy || submittingRef.current) {
      return;
    }

    const trimmed = repoUrl.trim();
    if (!trimmed) {
      reset();
      setUrlError('Vui lòng nhập link repository GitHub trước khi phân tích.');
      return;
    }
    if (!GITHUB_URL_PATTERN.test(trimmed)) {
      reset();
      setUrlError('Link chưa đúng. Dùng dạng https://github.com/username/repository.');
      return;
    }

    submittingRef.current = true;
    setUrlError(null);
    const cleanedUrl = trimmed.replace(/\/$/, '');

    setIsCheckingDuplicate(true);
    try {
      const branchCheck = await checkGithubBranchExists(cleanedUrl, branch);
      if (!branchCheck.ok) {
        reset();
        setUrlError(branchCheck.message);
        return;
      }

      const { projects } = await fetchLibraryProjects();
      const matched = findDuplicateLibraryProject(cleanedUrl, projects);
      lastMatchedProjectIdRef.current = matched?.projectId;
      if (matched) {
        setDuplicateConfirm({
          cleanedUrl,
          branch,
          existingProject: matched,
        });
        return;
      }
    } catch {
      // Nếu kiểm tra Kho tạm thời lỗi (không phải 403), vẫn tiếp tục luồng phân tích
    } finally {
      setIsCheckingDuplicate(false);
      submittingRef.current = false;
    }

    void start(cleanedUrl, branch);
  };

  const handleConfirmUpdate = async () => {
    if (!duplicateConfirm || submittingRef.current || isBusy) {
      return;
    }
    submittingRef.current = true;
    const { cleanedUrl, branch: targetBranch, existingProject } = duplicateConfirm;
    lastMatchedProjectIdRef.current = existingProject.projectId;
    setDuplicateConfirm(null);
    setIsCheckingDuplicate(true);
    try {
      const branchCheck = await checkGithubBranchExists(cleanedUrl, targetBranch);
      if (!branchCheck.ok) {
        reset();
        setUrlError(branchCheck.message);
        return;
      }
    } finally {
      setIsCheckingDuplicate(false);
      submittingRef.current = false;
    }
    void start(cleanedUrl, targetBranch);
  };

  const handleCancelDuplicate = () => {
    setDuplicateConfirm(null);
  };

  const fillSample = (url: string, sampleBranch: string) => {
    setRepoUrl(url);
    setBranch(sampleBranch);
    setUrlError(null);
  };

  const openDocs = () => {
    const projectId = (state.result as { project_id?: number } | undefined)?.project_id;
    if (projectId) {
      navigate(`/docs/${projectId}`, { state: { jobResult: state.result } });
      return;
    }
    navigate('/docs', { state: { jobResult: state.result } });
  };

  const activeRepoLabel = formatRepoLabel(
    state.repoUrl ?? (repoUrl.trim() || SAMPLE_REPOS[0].url)
  );
  const activeBranch = state.branch ?? branch;

  return (
    <div className="home">
      <div className="home-bg-waves" aria-hidden="true">
        <svg
          className="home-wave home-wave--left"
          viewBox="0 0 600 600"
          fill="none"
          preserveAspectRatio="none"
        >
          <path
            d="M-80 0 C 120 140, 260 280, 120 600 L -80 600 Z"
            fill="url(#homeWaveGradLeft)"
          />
          <defs>
            <linearGradient id="homeWaveGradLeft" x1="0" y1="0" x2="1" y2="1">
              <stop offset="0%" stopColor="#dbeafe" stopOpacity="0.55" />
              <stop offset="100%" stopColor="#eff6ff" stopOpacity="0" />
            </linearGradient>
          </defs>
        </svg>
        <svg
          className="home-wave home-wave--right"
          viewBox="0 0 600 600"
          fill="none"
          preserveAspectRatio="none"
        >
          <path
            d="M680 0 C 460 120, 340 310, 480 600 L 680 600 Z"
            fill="url(#homeWaveGradRight)"
          />
          <defs>
            <linearGradient id="homeWaveGradRight" x1="1" y1="0" x2="0" y2="1">
              <stop offset="0%" stopColor="#dbeafe" stopOpacity="0.5" />
              <stop offset="100%" stopColor="#eff6ff" stopOpacity="0" />
            </linearGradient>
          </defs>
        </svg>
      </div>

      <section className="home-panel" aria-labelledby="home-heading">
        <h1 id="home-heading" className="home-title">
          Phân tích dự án mới
        </h1>
        <p className="home-lead">
          Dán link GitHub, chọn nhánh và bắt đầu phân tích để tạo tài liệu kỹ thuật cho
          repository của bạn.
        </p>

        <div className="home-action-card">
          <form className="home-action-form" onSubmit={submit} noValidate>
            <svg
              className="home-github-icon"
              width="24"
              height="24"
              viewBox="0 0 24 24"
              fill="currentColor"
              aria-hidden="true"
            >
              <path d="M12 1.27a11 11 0 0 0-3.48 21.46c.55.09.73-.24.73-.53v-1.85c-3.03.66-3.67-1.45-3.67-1.45-.5-1.26-1.21-1.6-1.21-1.6-.99-.68.07-.67.07-.67 1.09.08 1.67 1.12 1.67 1.12.97 1.66 2.54 1.18 3.16.9.1-.7.38-1.18.69-1.45-2.42-.27-4.96-1.21-4.96-5.4 0-1.19.43-2.17 1.12-2.93-.11-.28-.49-1.39.11-2.89 0 0 .92-.29 3 1.12a10.4 10.4 0 0 1 5.46 0c2.09-1.41 3-1.12 3-1.12.6 1.5.22 2.61.11 2.89.7.76 1.12 1.74 1.12 2.93 0 4.2-2.55 5.13-4.98 5.39.39.34.74 1.01.74 2.04v3.02c0 .29.19.63.74.53A11 11 0 0 0 12 1.27Z" />
            </svg>

            <label className="visually-hidden" htmlFor="repo-url">
              Link GitHub
            </label>
            <input
              id="repo-url"
              className="home-url-input"
              type="url"
              inputMode="url"
              placeholder="https://github.com/username/repository"
              value={repoUrl}
              onChange={(e) => setRepoUrl(e.target.value)}
              disabled={isBusy}
              aria-invalid={urlError ? true : undefined}
              aria-describedby={urlError ? 'repo-url-error' : undefined}
            />

            <div className="home-branch-wrap">
              <svg
                className="home-branch-icon"
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <line x1="6" y1="3" x2="6" y2="15" />
                <circle cx="18" cy="6" r="3" />
                <circle cx="6" cy="18" r="3" />
                <path d="M18 9a9 9 0 0 1-9 9" />
              </svg>
              <label className="visually-hidden" htmlFor="repo-branch">
                Nhánh
              </label>
              <select
                id="repo-branch"
                className="home-branch-select"
                value={branch}
                onChange={(e) => setBranch(e.target.value)}
                disabled={isBusy || isLoadingBranches}
                title={branchNotice ?? 'Chọn nhánh của repository'}
              >
                {isLoadingBranches ? (
                  <option value={branch}>Đang tải nhánh...</option>
                ) : (
                  branches.map((name) => (
                    <option key={name} value={name}>
                      {name}
                    </option>
                  ))
                )}
              </select>
              <span className="branch-select-chevron" aria-hidden="true" />
            </div>

            <button type="submit" className="home-submit-btn" disabled={isBusy}>
              <svg
                width="12"
                height="12"
                viewBox="0 0 16 16"
                fill="currentColor"
                aria-hidden="true"
              >
                <path d="M3.5 2.5a.75.75 0 0 1 1.14-.64l8.5 5.5a.75.75 0 0 1 0 1.28l-8.5 5.5A.75.75 0 0 1 3.5 13.5v-11Z" />
              </svg>
              <span>
                {isCheckingDuplicate
                  ? 'Đang kiểm tra...'
                  : isAlreadyAnalyzingRedirecting
                    ? 'Đang chuyển trang...'
                    : 'Phân tích'}
              </span>
            </button>
          </form>

          <div className="home-card-divider" aria-hidden="true" />

          <div className="home-samples-row">
            <span className="home-samples-label">
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="1.8"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M9 18h6" />
                <path d="M10 22h4" />
                <path d="M12 2a7 7 0 0 0-4 12.74V16a1 1 0 0 0 1 1h6a1 1 0 0 0 1-1v-1.26A7 7 0 0 0 12 2Z" />
              </svg>
              <span>Thử ngay với:</span>
            </span>

            <div className="home-samples-pills">
              {SAMPLE_REPOS.map((sample) => (
                <button
                  key={sample.label}
                  type="button"
                  className="home-sample-pill"
                  onClick={() => fillSample(sample.url, sample.branch)}
                  disabled={isBusy}
                >
                  {sample.label}
                </button>
              ))}
            </div>
          </div>
        </div>

        {urlError && (
          <div id="repo-url-error" className="status-box status-box--error" role="alert">
            <strong className="status-box-title">
              {urlError.startsWith('Nhánh ') ? 'Nhánh không tồn tại' : 'Link GitHub không hợp lệ'}
            </strong>
            <p className="status-box-text">{urlError}</p>
          </div>
        )}

        {isProcessing && (
          <div className="status-box status-box--processing" role="status" aria-live="polite">
            <div className="status-box-head">
              <div className="status-title-row">
                <span className="status-spinner" aria-hidden="true" />
                <strong className="status-box-title">
                  {state.progress ? formatAnalysisStage(state.progress.stage) : 'Đang phân tích...'}
                </strong>
              </div>
              <button type="button" className="status-link-btn" onClick={cancel}>
                Hủy
              </button>
            </div>
            {state.progress ? (
              <>
                <div className="progress-track" aria-hidden="true">
                  <div
                    className="progress-bar"
                    style={{
                      width: `${Math.min(100, Math.max(0, state.progress.percent ?? 0))}%`,
                      animation: 'none',
                    }}
                  />
                </div>
                <p className="status-box-text">
                  {state.progress.message
                    ? `${state.progress.message} `
                    : `Đang xử lý ${activeRepoLabel} (${activeBranch}). `}
                  <strong>
                    {typeof state.progress.percent === 'number' ? `${state.progress.percent}%` : ''}
                  </strong>
                  {' · '}
                  Đã chạy {state.progress.elapsed_seconds ?? elapsedTicker}s
                </p>
              </>
            ) : (
              <>
                <div className="progress-track" aria-hidden="true">
                  <div className="progress-bar" />
                </div>
                <p className="status-box-text">
                  Đang phân tích... <code>{activeRepoLabel}</code> ({activeBranch})
                </p>
              </>
            )}
            <p className="status-box-meta">
              {state.jobId ? `job_id: ${state.jobId}` : 'Đang gửi yêu cầu tới máy chủ'}
            </p>
          </div>
        )}

        {alreadyAnalyzingInfo && (() => {
          const conflictProgress = alreadyAnalyzingInfo.progress;
          const pct = conflictProgress?.progress_percent ?? conflictProgress?.percent;
          const hasPct = typeof pct === 'number';
          const stageLabel = formatAnalysisStage(conflictProgress?.stage);
          const trimmedMsg = conflictProgress?.message?.trim();
          const activeStatusText =
            trimmedMsg || formatActiveStageMessage(conflictProgress?.stage);
          const elapsed = conflictProgress?.elapsed_seconds;

          return (
            <div
              className="status-box status-box--processing already-analyzing-banner"
              role="status"
              aria-live="polite"
            >
              <div className="status-box-head">
                <div className="status-title-row">
                  <span className="status-spinner" aria-hidden="true" />
                  <strong className="status-box-title">
                    {alreadyAnalyzingInfo.message ||
                      'Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.'}
                  </strong>
                </div>
                {alreadyAnalyzingTargetId && (
                  <button
                    type="button"
                    className="status-link-btn"
                    onClick={() => {
                      const nextState = {
                        repoUrl: state.repoUrl ?? repoUrl,
                        branch: state.branch ?? branch,
                        jobId: alreadyAnalyzingInfo.jobId,
                        notice: alreadyAnalyzingInfo.message,
                        initialProgress: conflictProgress,
                      };
                      reset();
                      navigate(`/analyze/${encodeURIComponent(alreadyAnalyzingTargetId)}`, {
                        replace: true,
                        state: nextState,
                      });
                    }}
                  >
                    Xem tiến trình ngay
                  </button>
                )}
              </div>

              <div className="already-analyzing-banner__meta">
                <span className="already-analyzing-banner__stage">{stageLabel}</span>
                {hasPct && (
                  <span className="analyze-percent-badge">{pct}%</span>
                )}
                {typeof elapsed === 'number' && (
                  <span className="already-analyzing-banner__elapsed">
                    Đã chạy: {formatElapsedDuration(elapsed)}
                  </span>
                )}
              </div>

              <div
                className="progress-track"
                role="progressbar"
                aria-valuemin={0}
                aria-valuemax={100}
                aria-valuenow={hasPct ? pct : undefined}
                aria-label="Tiến trình dự án đang phân tích"
              >
                {hasPct ? (
                  <div
                    className="progress-bar progress-bar--determinate"
                    style={{ width: `${pct}%` }}
                  />
                ) : (
                  <div className="progress-bar progress-bar--indeterminate" />
                )}
              </div>

              <p className="status-box-text">{activeStatusText}</p>
            </div>
          );
        })()}

        {errorText && (
          <div className="status-box status-box--error" role="alert">
            <strong className="status-box-title">{errorText.title}</strong>
            <p className="status-box-text">
              {retryCountdown !== null
                ? `Dịch vụ đang bận, thử lại sau ${retryCountdown} giây.`
                : errorText.detail}
            </p>
            <div className="status-actions">
              <button
                type="button"
                className="status-btn status-btn--danger"
                onClick={() => void submit()}
                disabled={retryCountdown !== null && retryCountdown > 0}
              >
                {retryCountdown !== null && retryCountdown > 0
                  ? `Thử lại (${retryCountdown}s)`
                  : 'Thử lại'}
              </button>
              <button type="button" className="status-link-btn" onClick={reset}>
                Đóng
              </button>
            </div>
          </div>
        )}

        {state.phase === 'done' && state.result && (
          <div className="status-box status-box--done" role="status">
            <strong className="status-box-title">Phân tích hoàn tất</strong>
            <p className="status-box-text">
              Repository <code>{formatRepoLabel(state.result.repo_url ?? state.repoUrl)}</code>{' '}
              (nhánh <code>{state.result.branch ?? activeBranch}</code>, commit{' '}
              <code>{state.result.commit_sha.slice(0, 8)}</code>) đã tạo xong{' '}
              <strong>{state.result.documents.length}</strong> tài liệu kỹ thuật
              {state.usingMock ? ' (dữ liệu mẫu cục bộ)' : ''}.
            </p>
            <div className="status-actions">
              <button type="button" className="status-btn status-btn--success" onClick={openDocs}>
                Mở tài liệu
              </button>
              <button type="button" className="status-link-btn" onClick={reset}>
                Đặt lại
              </button>
            </div>
          </div>
        )}
      </section>

      {duplicateConfirm && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-labelledby="duplicate-dialog-title"
        >
          <div className="modal-card">
            <div className="modal-head">
              <span className="modal-badge">Trùng repository trong Kho</span>
              <h2 id="duplicate-dialog-title" className="modal-title">
                Dự án đã có, bạn muốn cập nhật?
              </h2>
            </div>
            <p className="modal-desc">
              Repository <code>{duplicateConfirm.existingProject.name}</code> (
              <code>{duplicateConfirm.existingProject.repoUrl}</code>) hiện đã có trong Kho
              {duplicateConfirm.existingProject.branch
                ? ` ở nhánh ${duplicateConfirm.existingProject.branch}`
                : ''}
              . Bạn có muốn chạy phân tích lại để cập nhật tài liệu mới nhất không?
            </p>
            <div className="modal-actions">
              <button
                type="button"
                className="modal-btn modal-btn--secondary"
                onClick={handleCancelDuplicate}
              >
                Hủy
              </button>
              <button
                type="button"
                className="modal-btn modal-btn--primary"
                onClick={handleConfirmUpdate}
              >
                Xác nhận cập nhật
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
