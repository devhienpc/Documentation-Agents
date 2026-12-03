import { NavLink, Route, Routes } from 'react-router-dom';
import { CodeViewerProvider } from './context/CodeViewerContext';
import HomePage from './pages/HomePage';
import DocsPage from './pages/DocsPage';
import ChatPage from './pages/ChatPage';
import DriftPage from './pages/DriftPage';

/**
 * Component gốc cấu hình thanh điều hướng, CodeViewerProvider và React Router cho 4 trang chính.
 */
export default function App() {
  return (
    <CodeViewerProvider>
      <div className="app-shell">
        <nav className="app-nav" aria-label="Điều hướng chính">
          <span className="app-nav__brand">docs-portal</span>
          <div className="app-nav__links">
            <NavLink to="/" end className={({ isActive }) => (isActive ? 'is-active' : '')}>
              Trang chủ
            </NavLink>
            <NavLink to="/docs" className={({ isActive }) => (isActive ? 'is-active' : '')}>
              Tài liệu
            </NavLink>
            <NavLink to="/chat" className={({ isActive }) => (isActive ? 'is-active' : '')}>
              Hỏi đáp
            </NavLink>
            <NavLink to="/drift" className={({ isActive }) => (isActive ? 'is-active' : '')}>
              Kiểm tra Drift
            </NavLink>
          </div>
        </nav>

        <main className="app-main">
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/docs" element={<DocsPage />} />
            <Route path="/chat" element={<ChatPage />} />
            <Route path="/drift" element={<DriftPage />} />
          </Routes>
        </main>
      </div>
    </CodeViewerProvider>
  );
}
