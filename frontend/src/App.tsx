import { useEffect, useState } from 'react';
import { Navigate, NavLink, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { FORBIDDEN_MESSAGE } from './api/client';
import BearMascot from './components/BearMascot';
import GlobalErrorBoundary from './components/GlobalErrorBoundary';
import ProtectedRoute from './components/ProtectedRoute';
import { AnalyzeProvider } from './context/AnalyzeContext';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ChatSessionProvider } from './context/ChatSessionContext';
import { CodeViewerProvider } from './context/CodeViewerContext';
import AdminUsersPage from './pages/AdminUsersPage';
import AnalyzeProgressPage from './pages/AnalyzeProgressPage';
import ChatPage from './pages/ChatPage';
import DocsPage from './pages/DocsPage';
import DriftPage from './pages/DriftPage';
import HomePage from './pages/HomePage';
import LibraryPage from './pages/LibraryPage';
import LoginPage from './pages/LoginPage';
import RegisterPage from './pages/RegisterPage';
import { FORBIDDEN_EVENT, UNAUTHORIZED_EVENT } from './utils/authStorage';
import { useNetworkStatus } from './utils/networkStatus';

function BrandMark() {
  return (
    <span className="app-brand-mark" aria-hidden="true">
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round">
        <path d="M4 19.5v-15A2.5 2.5 0 0 1 6.5 2H19a1 1 0 0 1 1 1v18a1 1 0 0 1-1 1H6.5a1 1 0 0 1 0-5H20" />
        <path d="M9 8h6" />
        <path d="M9 12h4" />
      </svg>
    </span>
  );
}

function ThemeToggleIcon({ theme }: { theme: 'light' | 'dark' }) {
  if (theme === 'dark') {
    return (
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <circle cx="12" cy="12" r="4" />
        <path d="M12 2v2" />
        <path d="M12 20v2" />
        <path d="m4.93 4.93 1.41 1.41" />
        <path d="m17.66 17.66 1.41 1.41" />
        <path d="M2 12h2" />
        <path d="M20 12h2" />
        <path d="m6.34 17.66-1.41 1.41" />
        <path d="m19.07 4.93-1.41 1.41" />
      </svg>
    );
  }
  return (
    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.9" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />
    </svg>
  );
}

function AppShell() {
  const { isAuthenticated, user, logout, hasRole } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const { isOffline } = useNetworkStatus();
  const [forbiddenBanner, setForbiddenBanner] = useState<string | null>(null);
  const [theme, setTheme] = useState<'light' | 'dark'>(() => {
    try {
      return localStorage.getItem('docs-portal-theme') === 'light' ? 'light' : 'dark';
    } catch {
      return 'dark';
    }
  });

  const canDevOrAdmin = hasRole('DEV', 'ADMIN');
  const isAdmin = hasRole('ADMIN');

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    try {
      localStorage.setItem('docs-portal-theme', theme);
    } catch {
      // ignore storage errors
    }
  }, [theme]);

  useEffect(() => {
    const selector =
      '.library-card, .drift-card, .home-action-card, .login-card, .chat-box, .specs-card, .mermaid-card';
    const handlePointerMove = (e: PointerEvent) => {
      const target = (e.target as HTMLElement | null)?.closest(selector) as HTMLElement | null;
      if (!target) return;
      const rect = target.getBoundingClientRect();
      target.style.setProperty('--mx', `${e.clientX - rect.left}px`);
      target.style.setProperty('--my', `${e.clientY - rect.top}px`);
    };
    window.addEventListener('pointermove', handlePointerMove, { passive: true });
    return () => window.removeEventListener('pointermove', handlePointerMove);
  }, []);

  useEffect(() => {
    const handleForbidden = (event: Event) => {
      const detail = (event as CustomEvent<{ message?: string }>).detail;
      setForbiddenBanner(detail?.message || FORBIDDEN_MESSAGE);
    };
    window.addEventListener(FORBIDDEN_EVENT, handleForbidden);
    return () => window.removeEventListener(FORBIDDEN_EVENT, handleForbidden);
  }, []);

  useEffect(() => {
    const handleUnauthorized = (event: Event) => {
      setForbiddenBanner(null);
      const detail = (event as CustomEvent<{ path?: string; message?: string }>).detail;
      if (location.pathname.startsWith('/login')) {
        return;
      }
      const currentPath =
        detail?.path || `${location.pathname}${location.search}` || '/library';
      const target =
        currentPath && !currentPath.startsWith('/login')
          ? `/login?redirect=${encodeURIComponent(currentPath)}&reason=session_expired`
          : '/login?reason=session_expired';
      navigate(target, {
        replace: true,
        state: {
          from: currentPath,
          sessionExpiredMessage:
            detail?.message || 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại để tiếp tục.',
        },
      });
    };
    window.addEventListener(UNAUTHORIZED_EVENT, handleUnauthorized);
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, handleUnauthorized);
  }, [location.pathname, location.search, navigate]);

  useEffect(() => {
    setForbiddenBanner(null);
  }, [location.pathname]);

  const navClassName = ({ isActive }: { isActive: boolean }) =>
    `app-nav-link${isActive ? ' is-active' : ''}`;

  const handleLogout = () => {
    setForbiddenBanner(null);
    logout();
    navigate('/login', { replace: true });
  };

  const toggleTheme = () => {
    setTheme((prev) => (prev === 'dark' ? 'light' : 'dark'));
  };

  const userInitial = (user?.name || 'U').trim().charAt(0).toUpperCase();

  return (
    <div className="app-shell">
      <div className="aurora-backdrop" aria-hidden="true">
        <span className="aurora-orb aurora-orb--violet" />
        <span className="aurora-orb aurora-orb--cyan" />
        <span className="aurora-orb aurora-orb--emerald" />
        <span className="aurora-grid" />
      </div>
      {isAuthenticated && (
        <nav className="app-nav">
          <div className="app-nav-left">
            <NavLink to="/library" className="app-brand">
              <BrandMark />
              <span>Docs Portal</span>
            </NavLink>

            <div className="app-nav-links">
              <NavLink to="/library" className={navClassName}>
                Kho
              </NavLink>

              {canDevOrAdmin && (
                <>
                  <NavLink to="/analyze" className={navClassName}>
                    Phân tích dự án mới
                  </NavLink>
                  <NavLink to="/chat" className={navClassName}>
                    Chat
                  </NavLink>
                  <NavLink to="/drift" className={navClassName}>
                    Cảnh báo
                  </NavLink>
                </>
              )}

              {isAdmin && (
                <NavLink to="/admin/users" className={navClassName}>
                  Quản trị người dùng
                </NavLink>
              )}
            </div>
          </div>

          {user && (
            <div className="app-nav-user">
              <button
                type="button"
                className="app-theme-toggle"
                onClick={toggleTheme}
                aria-label={theme === 'dark' ? 'Chuyển sang giao diện sáng' : 'Chuyển sang giao diện tối'}
                title={theme === 'dark' ? 'Chuyển sang giao diện sáng' : 'Chuyển sang giao diện tối'}
              >
                <ThemeToggleIcon theme={theme} />
              </button>
              <div className="app-user-chip">
                <span className="app-user-avatar" aria-hidden="true">{userInitial}</span>
                <span className="app-user-name">{user.name}</span>
                <span className="app-user-role">{user.role}</span>
              </div>
              <button
                type="button"
                className="app-logout-btn"
                onClick={handleLogout}
              >
                Đăng xuất
              </button>
            </div>
          )}
        </nav>
      )}

      {isOffline && (
        <div className="global-offline-banner" role="status" aria-live="polite">
          <span className="global-offline-banner__dot" aria-hidden="true" />
          <span>
            Bạn đang offline — Mất kết nối mạng. Thông báo này sẽ tự động ẩn khi có mạng trở lại.
          </span>
        </div>
      )}

      {isAuthenticated && forbiddenBanner && (
        <div className="global-forbidden-banner" role="alert">
          <div className="global-forbidden-banner__content">
            <strong>HTTP 403 Forbidden:</strong> <span>{forbiddenBanner}</span>
          </div>
          <button
            type="button"
            className="global-forbidden-banner__close"
            onClick={() => setForbiddenBanner(null)}
            aria-label="Đóng thông báo lỗi phân quyền"
          >
            Đóng
          </button>
        </div>
      )}

      <main className="app-main">
        <GlobalErrorBoundary onGoHome={() => navigate('/library', { replace: true })}>
          <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route
            path="/"
            element={
              <ProtectedRoute>
                <Navigate to="/library" replace />
              </ProtectedRoute>
            }
          />

          <Route
            path="/library"
            element={
              <ProtectedRoute>
                <LibraryPage />
              </ProtectedRoute>
            }
          />

          <Route
            path="/docs"
            element={
              <ProtectedRoute>
                <DocsPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/docs/:projectId"
            element={
              <ProtectedRoute>
                <DocsPage />
              </ProtectedRoute>
            }
          />

          <Route
            path="/analyze"
            element={
              <ProtectedRoute allowedRoles={['DEV', 'ADMIN']}>
                <HomePage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/analyze/:projectId"
            element={
              <ProtectedRoute allowedRoles={['DEV', 'ADMIN']}>
                <AnalyzeProgressPage />
              </ProtectedRoute>
            }
          />

          <Route
            path="/chat"
            element={
              <ProtectedRoute allowedRoles={['DEV', 'ADMIN']}>
                <ChatPage />
              </ProtectedRoute>
            }
          />

          <Route
            path="/drift"
            element={
              <ProtectedRoute allowedRoles={['DEV', 'ADMIN']}>
                <DriftPage />
              </ProtectedRoute>
            }
          />

          <Route
            path="/admin/users"
            element={
              <ProtectedRoute allowedRoles={['ADMIN']}>
                <AdminUsersPage />
              </ProtectedRoute>
            }
          />

          <Route
            path="*"
            element={
              <ProtectedRoute>
                <Navigate to="/library" replace />
              </ProtectedRoute>
            }
          />
        </Routes>
        </GlobalErrorBoundary>
      </main>

      {isAuthenticated && canDevOrAdmin && <BearMascot />}
    </div>
  );
}

/**
 * Component gốc cấu hình AuthProvider, phân quyền RBAC, thanh điều hướng và React Router.
 */
export default function App() {
  return (
    <AuthProvider>
      <AnalyzeProvider>
        <ChatSessionProvider>
          <CodeViewerProvider>
            <AppShell />
          </CodeViewerProvider>
        </ChatSessionProvider>
      </AnalyzeProvider>
    </AuthProvider>
  );
}
