import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '../api/client';
import { fetchLibraryProjects } from '../api/libraryApi';
import { useAuth } from '../context/AuthContext';
import type { LibraryProject } from '../data/mockLibraryData';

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

/**
 * Trang Kho (/library):
 * Hiển thị danh sách các dự án đã phân tích.
 * VIEWER chỉ xem được Kho và mở đọc tài liệu; DEV và ADMIN có thêm nút chuyển tới Phân tích dự án mới.
 */
export default function LibraryPage() {
  const navigate = useNavigate();
  const { hasRole } = useAuth();
  const canAnalyze = hasRole('DEV', 'ADMIN');

  const [projects, setProjects] = useState<LibraryProject[]>([]);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const [usingMock, setUsingMock] = useState<boolean>(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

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
        if (err instanceof ApiError) {
          setErrorMessage(err.message);
        } else {
          setErrorMessage('Không thể tải danh sách dự án trong Kho.');
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setIsLoading(false);
        }
      });

    return () => controller.abort();
  }, []);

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

          {canAnalyze && (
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
              {canAnalyze
                ? 'Chưa có repository nào được phân tích. Hãy vào mục Phân tích dự án mới để nhập link GitHub.'
                : 'Hiện chưa có dự án nào sẵn sàng trong Kho tài liệu. Vui lòng liên hệ DEV hoặc ADMIN để phân tích dự án.'}
            </p>
            {canAnalyze && (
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
              const shortCommit = project.commitSha ? project.commitSha.slice(0, 7) : '—';
              return (
                <button
                  key={project.projectId}
                  type="button"
                  className="library-card"
                  onClick={() =>
                    navigate(`/docs/${encodeURIComponent(project.projectId)}`, {
                      state: { projectId: project.projectId, project },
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
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
