import { useEffect, useState } from 'react';
import { Navigate, NavLink, Route, Routes, useNavigate } from 'react-router-dom';
import { FORBIDDEN_MESSAGE } from './api/client';
import BearMascot from './components/BearMascot';
import ProtectedRoute from './components/ProtectedRoute';
import { AnalyzeProvider } from './context/AnalyzeContext';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ChatSessionProvider } from './context/ChatSessionContext';
import { CodeViewerProvider } from './context/CodeViewerContext';
import AdminUsersPage from './pages/AdminUsersPage';
import ChatPage from './pages/ChatPage';
import DocsPage from './pages/DocsPage';
import DriftPage from './pages/DriftPage';
import HomePage from './pages/HomePage';
import LibraryPage from './pages/LibraryPage';
import LoginPage from './pages/LoginPage';
import RegisterPage from './pages/RegisterPage';
import { FORBIDDEN_EVENT } from './utils/authStorage';

function AppShell() {
  const { isAuthenticated, user, logout, hasRole } = useAuth();
  const navigate = useNavigate();
  const [forbiddenBanner, setForbiddenBanner] = useState<string | null>(null);

  const canDevOrAdmin = hasRole('DEV', 'ADMIN');
  const isAdmin = hasRole('ADMIN');

  useEffect(() => {
    const handleForbidden = (event: Event) => {
      const detail = (event as CustomEvent<{ message?: string }>).detail;
      setForbiddenBanner(detail?.message || FORBIDDEN_MESSAGE);
    };
    window.addEventListener(FORBIDDEN_EVENT, handleForbidden);
    return () => window.removeEventListener(FORBIDDEN_EVENT, handleForbidden);
  }, []);

  const navClassName = ({ isActive }: { isActive: boolean }) =>
    `app-nav-link${isActive ? ' is-active' : ''}`;

  const handleLogout = () => {
    setForbiddenBanner(null);
    logout();
    navigate('/login', { replace: true });
  };

  return (
    <div className="app-shell">
      {isAuthenticated && (
        <nav className="app-nav">
          <div className="app-nav-left">
            <NavLink to="/library" className="app-brand">
              Docs Portal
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
              <span className="app-user-name">{user.name}</span>
              <span className="app-user-role">{user.role}</span>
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
