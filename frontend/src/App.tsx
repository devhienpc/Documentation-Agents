import { NavLink, Route, Routes, useNavigate } from 'react-router-dom';
import BearMascot from './components/BearMascot';
import ProtectedRoute from './components/ProtectedRoute';
import { AnalyzeProvider } from './context/AnalyzeContext';
import { AuthProvider, useAuth } from './context/AuthContext';
import { ChatSessionProvider } from './context/ChatSessionContext';
import { CodeViewerProvider } from './context/CodeViewerContext';
import HomePage from './pages/HomePage';
import LibraryPage from './pages/LibraryPage';
import DocsPage from './pages/DocsPage';
import ChatPage from './pages/ChatPage';
import DriftPage from './pages/DriftPage';
import LoginPage from './pages/LoginPage';
import RegisterPage from './pages/RegisterPage';

function AppShell() {
  const { isAuthenticated, user, logout } = useAuth();
  const navigate = useNavigate();

  const navClassName = ({ isActive }: { isActive: boolean }) =>
    `app-nav-link${isActive ? ' is-active' : ''}`;

  const handleLogout = () => {
    logout();
    navigate('/login', { replace: true });
  };

  return (
    <div className="app-shell">
      {isAuthenticated && (
        <nav className="app-nav">
          <div className="app-nav-left">
            <NavLink to="/" className="app-brand">
              Docs Portal
            </NavLink>

            <div className="app-nav-links">
              <NavLink to="/" end className={navClassName}>
                Trang chủ
              </NavLink>
              <NavLink to="/library" className={navClassName}>
                Kho tài liệu
              </NavLink>
              <NavLink to="/docs" className={navClassName}>
                Tài liệu
              </NavLink>
              <NavLink to="/chat" className={navClassName}>
                Hỏi đáp
              </NavLink>
              <NavLink to="/drift" className={navClassName}>
                Kiểm tra Drift
              </NavLink>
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

      <main className="app-main">
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/register" element={<RegisterPage />} />
          <Route
            path="/"
            element={
              <ProtectedRoute>
                <HomePage />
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
            path="/chat"
            element={
              <ProtectedRoute>
                <ChatPage />
              </ProtectedRoute>
            }
          />
          <Route
            path="/drift"
            element={
              <ProtectedRoute>
                <DriftPage />
              </ProtectedRoute>
            }
          />
        </Routes>
      </main>

      {isAuthenticated && <BearMascot />}
    </div>
  );
}

/**
 * Component gốc cấu hình AuthProvider, thanh điều hướng, CodeViewerProvider và React Router.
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
