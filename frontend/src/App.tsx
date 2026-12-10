import { NavLink, Route, Routes } from 'react-router-dom';
import BearMascot from './components/BearMascot';
import { AnalyzeProvider } from './context/AnalyzeContext';
import { ChatSessionProvider } from './context/ChatSessionContext';
import { CodeViewerProvider } from './context/CodeViewerContext';
import HomePage from './pages/HomePage';
import DocsPage from './pages/DocsPage';
import ChatPage from './pages/ChatPage';
import DriftPage from './pages/DriftPage';

/**
 * Component gốc cấu hình thanh điều hướng, CodeViewerProvider và React Router cho 4 trang chính.
 */
export default function App() {
  const navClassName = ({ isActive }: { isActive: boolean }) =>
    `app-nav-link${isActive ? ' is-active' : ''}`;

  return (
    <AnalyzeProvider>
      <ChatSessionProvider>
        <CodeViewerProvider>
          <div className="app-shell">
        <nav className="app-nav">
          <NavLink to="/" className="app-brand">
            Docs Portal
          </NavLink>

          <div className="app-nav-links">
            <NavLink to="/" end className={navClassName}>
              Trang chủ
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
        </nav>

        <main className="app-main">
          <Routes>
            <Route path="/" element={<HomePage />} />
            <Route path="/docs" element={<DocsPage />} />
            <Route path="/chat" element={<ChatPage />} />
            <Route path="/drift" element={<DriftPage />} />
          </Routes>
        </main>

            <BearMascot />
          </div>
        </CodeViewerProvider>
      </ChatSessionProvider>
    </AnalyzeProvider>
  );
}
