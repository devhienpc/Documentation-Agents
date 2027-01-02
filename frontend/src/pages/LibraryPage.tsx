import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { describeError } from '../api/client';
import { deleteLibraryProject, fetchLibraryProjects } from '../api/libraryApi';
import { useAuth } from '../context/AuthContext';
import type { LibraryProject } from '../data/mockLibraryData';
import { formatAnalysisStage, isAnalyzingStatus } from '../utils/analysisProgress';

function formatAnalyzedDate(rawDate: string): string {
  if (!rawDate) {
    return '—';
  }
  const date = new Date(rawDate);
  if (Number.isNaN(date.getTime())) {
    return rawDate;
  }
  const day = String(date.getDate()).padStart(2, '0');
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const year = date.getFullYear();
  return `${day}/${month}/${year}`;
}

function TrashIcon() {
  return (
    <svg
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
      <polyline points="3 6 5 6 21 6" />
      <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
      <path d="M10 11v6" />
      <path d="M14 11v6" />
      <path d="M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2" />
    </svg>
  );
}

/**
 * Trang Kho (/library):
 * Hiển thị danh sách các dự án đã phân tích.
 * VIEWER chỉ xem được Kho và mở đọc tài liệu; DEV và ADMIN thấy thêm nút Phân tích dự án mới và nút Xóa repo.
 */
export default function LibraryPage() {
  const navigate = useNavigate();
  const { hasRole } = useAuth();
  const canManageProjects = hasRole('DEV', 'ADMIN');

  const [projects, setProjects] = useState<LibraryProject[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [usingMock, setUsingMock] = useState<boolean>(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [deleteSuccessMsg, setDeleteSuccessMsg] = useState<string | null>(null);
  const [deleteErrorMsg, setDeleteErrorMsg] = useState<string | null>(null);
  const [pendingDelete, setPendingDelete] = useState<LibraryProject | null>(null);
  const [deletingProjectId, setDeletingProjectId] = useState<string | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    setIsLoading(true);
    setErrorMessage(null);

    fetchLibraryProjects(controller.signal)
      .then((res) => {
        if (controller.signal.aborted) {
          return;
        }
        setProjects(res.projects);
        setUsingMock(res.usingMock);
      })
      .catch((err) => {
        if (controller.signal.aborted) {
          return;
        }
        setErrorMessage(describeError(err).detail);
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setIsLoading(false);
        }
      });

    return () => controller.abort();
  }, []);

  const handleOpenDeleteModal = (project: LibraryProject) => {
    if (!canManageProjects || deletingProjectId !== null) {
      return;
    }
    setDeleteErrorMsg(null);
    setDeleteSuccessMsg(null);
    setPendingDelete(project);
  };

  const handleCancelDelete = () => {
    if (deletingProjectId !== null) {
      return;
    }
    setPendingDelete(null);
  };

  const handleConfirmDelete = async () => {
    if (!pendingDelete || !canManageProjects || deletingProjectId !== null) {
      return;
    }

    const target = pendingDelete;
    setDeletingProjectId(target.projectId);
    setDeleteErrorMsg(null);
    setDeleteSuccessMsg(null);

    try {
      await deleteLibraryProject(target.projectId, usingMock);
      setProjects((prev) => prev.filter((item) => item.projectId !== target.projectId));
      setPendingDelete(null);
      setDeleteSuccessMsg(
        `Đã xóa repo "${target.name}" khỏi Kho thành công.`
      );
    } catch (err) {
      setPendingDelete(null);
      setDeleteErrorMsg(`Xóa repo "${target.name}" thất bại: ${describeError(err).detail}`);
    } finally {
      setDeletingProjectId(null);
    }
  };

  return (
    <div className="library-page">
      <div className="library-container">
        <header className="library-header">
          <div className="library-header-text">
            <h1 className="library-title">Kho tài liệu</h1>
            <p className="library-subtitle">
              Danh sách các repository đã phân tích tài liệu kỹ thuật.
              {usingMock ? ' (Đang hiển thị dữ liệu mẫu cục bộ)' : ''}
            </p>
          </div>

          {canManageProjects && (
            <div className="library-header-actions">
              <button
                type="button"
                className="library-new-btn"
                onClick={() => navigate('/analyze')}
              >
                + Phân tích dự án mới
              </button>
            </div>
          )}
        </header>

        {errorMessage && (
          <div className="status-box status-box--error" role="alert" style={{ marginBottom: 18 }}>
            <strong className="status-box-title">Không thể tải Kho tài liệu</strong>
            <p className="status-box-text">{errorMessage}</p>
          </div>
        )}

        {deleteSuccessMsg && (
          <div className="library-feedback library-feedback--success" role="status">
            <span>{deleteSuccessMsg}</span>
            <button
              type="button"
              className="library-feedback-close"
              onClick={() => setDeleteSuccessMsg(null)}
              aria-label="Đóng thông báo thành công"
            >
              Đóng
            </button>
          </div>
        )}

        {deleteErrorMsg && (
          <div className="library-feedback library-feedback--error" role="alert">
            <span>{deleteErrorMsg}</span>
            <button
              type="button"
              className="library-feedback-close"
              onClick={() => setDeleteErrorMsg(null)}
              aria-label="Đóng thông báo lỗi"
            >
              Đóng
            </button>
          </div>
        )}

        {isLoading ? (
          <div className="library-grid" aria-busy="true" aria-label="Đang tải Kho tài liệu">
            {[1, 2, 3].map((item) => (
              <div key={item} className="library-card library-card--skeleton">
                <div className="skeleton skeleton-line skeleton-line--title" />
                <div className="skeleton skeleton-line" />
                <div className="skeleton skeleton-line skeleton-line--short" />
              </div>
            ))}
          </div>
        ) : projects.length === 0 ? (
          <section className="library-empty" aria-label="Kho tài liệu trống">
            <h2 className="library-empty-title">Chưa có dự án nào trong Kho</h2>
            <p className="library-empty-desc">
              {canManageProjects
                ? 'Kho hiện đang trống hoặc bạn vừa xóa hết dự án. Hãy vào mục Phân tích dự án mới để nhập link GitHub.'
                : 'Hiện chưa có dự án nào sẵn sàng trong Kho tài liệu. Vui lòng liên hệ DEV hoặc ADMIN để phân tích dự án.'}
            </p>
            {canManageProjects && (
              <button
                type="button"
                className="library-new-btn"
                onClick={() => navigate('/analyze')}
              >
                Phân tích dự án mới
              </button>
            )}
          </section>
        ) : (
          <div className="library-grid">
            {projects.map((project) => {
              const shortCommit = project.commitSha ? project.commitSha.slice(0, 8) : '—';
              const isDeletingThis = deletingProjectId === project.projectId;
              const isAnyDeleting = deletingProjectId !== null;
              const isAnalyzing = isAnalyzingStatus(project.status);
              const progressPct = project.progress?.progress_percent ?? project.progress?.percent;
              const hasProgressPercent = typeof progressPct === 'number';
              const cardTargetUrl =
                isAnalyzing && canManageProjects
                  ? `/analyze/${encodeURIComponent(project.projectId)}`
                  : `/docs/${encodeURIComponent(project.projectId)}`;

              return (
                <article
                  key={project.projectId}
                  className={`library-card${isDeletingThis ? ' is-deleting' : ''}`}
                >
                  <button
                    type="button"
                    className="library-card-body"
                    onClick={() =>
                      navigate(cardTargetUrl, {
                        state: {
                          projectId: project.projectId,
                          project,
                          repoUrl: project.repoUrl,
                          branch: project.branch,
                          initialProgress: project.progress,
                        },
                      })
                    }
                  >
                    <div className="library-card-top">
                      <span className="library-card-name">{project.name}</span>
                      {project.staleCount > 0 ? (
                        <span className="library-stale-badge">
                          {project.staleCount} tài liệu có thể đã cũ
                        </span>
                      ) : project.status ? (
                        <span className="library-status-badge">{project.status}</span>
                      ) : null}
                    </div>

                    <p className="library-card-repo">{project.repoUrl || 'Chưa có repo_url'}</p>

                    {canManageProjects && isAnalyzing && (
                      <div
                        className="library-card-progress"
                        aria-label="Tiến trình phân tích dự án"
                      >
                        <div className="library-card-progress-head">
                          <span className="library-card-progress-stage">
                            {formatAnalysisStage(project.progress?.stage)}
                          </span>
                          {hasProgressPercent && (
                            <span className="library-card-progress-pct">
                              {progressPct}%
                            </span>
                          )}
                        </div>
                        <div className="progress-track library-card-progress-track" aria-hidden="true">
                          {hasProgressPercent ? (
                            <div
                              className="progress-bar progress-bar--determinate"
                              style={{ width: `${progressPct}%` }}
                            />
                          ) : (
                            <div className="progress-bar progress-bar--indeterminate" />
                          )}
                        </div>
                      </div>
                    )}

                    <dl className="library-card-meta">
                      <div className="library-meta-item">
                        <dt>Nhánh</dt>
                        <dd className="is-mono">{project.branch}</dd>
                      </div>
                      <div className="library-meta-item">
                        <dt>Commit</dt>
                        <dd className="is-mono">{shortCommit}</dd>
                      </div>
                      <div className="library-meta-item">
                        <dt>Cập nhật</dt>
                        <dd>{formatAnalyzedDate(project.analyzedAt)}</dd>
                      </div>
                      <div className="library-meta-item">
                        <dt>Tài liệu</dt>
                        <dd>
                          {project.totalDocs > 0 ? `${project.totalDocs} tài liệu` : 'Xem chi tiết'}
                        </dd>
                      </div>
                    </dl>
                  </button>

                  {canManageProjects && (
                    <div className="library-card-actions">
                      <button
                        type="button"
                        className="library-open-btn"
                        onClick={() =>
                          navigate(cardTargetUrl, {
                            state: {
                              projectId: project.projectId,
                              project,
                              repoUrl: project.repoUrl,
                              branch: project.branch,
                              initialProgress: project.progress,
                            },
                          })
                        }
                      >
                        {isAnalyzing ? 'Xem tiến trình' : 'Xem tài liệu'}
                      </button>
                      <button
                        type="button"
                        className={`library-delete-btn${isDeletingThis ? ' is-deleting' : ''}`}
                        disabled={isAnyDeleting}
                        onClick={() => handleOpenDeleteModal(project)}
                        aria-label={`Xóa repo ${project.name}`}
                      >
                        {isDeletingThis ? (
                          <span className="status-spinner library-delete-spinner" aria-hidden="true" />
                        ) : (
                          <TrashIcon />
                        )}
                        <span>{isDeletingThis ? 'Đang xóa...' : 'Xóa'}</span>
                      </button>
                    </div>
                  )}
                </article>
              );
            })}
          </div>
        )}
      </div>

      {pendingDelete && (
        <div
          className="modal-backdrop"
          role="dialog"
          aria-modal="true"
          aria-labelledby="delete-project-dialog-title"
        >
          <div className="modal-card modal-card--danger">
            <div className="modal-head">
              <span className="modal-badge modal-badge--danger">Xóa repository</span>
              <h2 id="delete-project-dialog-title" className="modal-title">
                Xác nhận xóa khỏi Kho
              </h2>
            </div>
            <p className="modal-desc">
              Bạn có chắc muốn xóa repo <strong>{pendingDelete.name}</strong> khỏi Kho? Hành động
              này sẽ xóa toàn bộ dữ liệu và tài liệu đã phân tích.
            </p>
            <div className="modal-actions">
              <button
                type="button"
                className="modal-btn modal-btn--secondary"
                onClick={handleCancelDelete}
                disabled={deletingProjectId !== null}
              >
                Hủy
              </button>
              <button
                type="button"
                className="modal-btn modal-btn--danger"
                onClick={() => void handleConfirmDelete()}
                disabled={deletingProjectId !== null}
              >
                {deletingProjectId !== null && (
                  <span className="status-spinner library-delete-spinner--light" aria-hidden="true" />
                )}
                <span>{deletingProjectId !== null ? 'Đang xóa...' : 'Xác nhận xóa'}</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
