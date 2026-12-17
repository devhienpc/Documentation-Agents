import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { apiFetch } from '../api/client';
import {
  MOCK_LIBRARY_PROJECTS,
  type LibraryProject,
  type LibraryResponse,
} from '../data/mockLibraryData';

/**
 * Định dạng ngày phân tích (YYYY-MM-DD hoặc ISO) sang DD/MM/YYYY dễ đọc.
 */
function formatAnalyzedDate(rawDate: string): string {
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
 * Trang Kho tài liệu (/library):
 * Hiển thị lưới các repository đã phân tích, hỗ trợ chuyển nhanh sang trạng thái kho trống để kiểm thử.
 */
export default function LibraryPage() {
  const navigate = useNavigate();
  const [projects, setProjects] = useState<LibraryProject[]>(MOCK_LIBRARY_PROJECTS);
  const [isEmptyPreview, setIsEmptyPreview] = useState<boolean>(false);

  useEffect(() => {
    let cancelled = false;
    apiFetch<LibraryResponse | LibraryProject[]>('/api/library')
      .then((data) => {
        if (cancelled) {
          return;
        }
        const list = Array.isArray(data) ? data : data?.projects;
        if (Array.isArray(list)) {
          setProjects(list);
        }
      })
      .catch(() => {
        // Giữ dữ liệu mẫu MOCK_LIBRARY_PROJECTS khi backend chưa có endpoint GET /api/library
      });

    return () => {
      cancelled = true;
    };
  }, []);

  const displayedProjects = isEmptyPreview ? [] : projects;

  return (
    <div className="library-page">
      <div className="library-container">
        <header className="library-header">
          <div className="library-header-text">
            <h1 className="library-title">Kho tài liệu</h1>
            <p className="library-subtitle">
              Danh sách các repository đã phân tích tài liệu kỹ thuật.
            </p>
          </div>

          <div className="library-header-actions">
            <button
              type="button"
              className="library-toggle-btn"
              onClick={() => setIsEmptyPreview((prev) => !prev)}
            >
              {isEmptyPreview ? 'Xem dữ liệu mẫu' : 'Xem kho trống'}
            </button>
            <button
              type="button"
              className="library-new-btn"
              onClick={() => navigate('/')}
            >
              Phân tích repo mới
            </button>
          </div>
        </header>

        {displayedProjects.length === 0 ? (
          <section className="library-empty" aria-label="Kho tài liệu trống">
            <h2 className="library-empty-title">Chưa có tài liệu nào trong kho</h2>
            <p className="library-empty-desc">
              Bạn chưa phân tích repository nào hoặc kho hiện đang trống. Hãy nhập link GitHub để bắt đầu tạo tài liệu kỹ thuật.
            </p>
            <button
              type="button"
              className="library-new-btn"
              onClick={() => navigate('/')}
            >
              Phân tích repository mới
            </button>
          </section>
        ) : (
          <div className="library-grid">
            {displayedProjects.map((project) => {
              const shortCommit = project.commitSha.slice(0, 7);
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
                    {project.staleCount > 0 && (
                      <span className="library-stale-badge">
                        {project.staleCount} tài liệu có thể đã cũ
                      </span>
                    )}
                  </div>

                  <p className="library-card-repo">{project.repoUrl}</p>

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
                      <dt>Ngày phân tích</dt>
                      <dd>{formatAnalyzedDate(project.analyzedAt)}</dd>
                    </div>
                    <div className="library-meta-item">
                      <dt>Tổng tài liệu</dt>
                      <dd>{project.totalDocs} tài liệu</dd>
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
