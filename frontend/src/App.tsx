import { Link, Route, Routes } from 'react-router-dom';
import HomePage from './pages/HomePage';
import DocsPage from './pages/DocsPage';
import ChatPage from './pages/ChatPage';
import DriftPage from './pages/DriftPage';

/**
 * Component gốc cấu hình thanh điều hướng và React Router cho 4 trang chính.
 */
export default function App() {
  return (
    <div>
      <nav style={{ display: 'flex', gap: '16px', padding: '12px', borderBottom: '1px solid #ddd' }}>
        <Link to="/">Trang chủ</Link>
        <Link to="/docs">Tài liệu</Link>
        <Link to="/chat">Hỏi đáp</Link>
        <Link to="/drift">Kiểm tra Drift</Link>
      </nav>

      <main style={{ padding: '16px' }}>
        <Routes>
          <Route path="/" element={<HomePage />} />
          <Route path="/docs" element={<DocsPage />} />
          <Route path="/chat" element={<ChatPage />} />
          <Route path="/drift" element={<DriftPage />} />
        </Routes>
      </main>
    </div>
  );
}
