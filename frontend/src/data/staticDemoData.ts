import type { ChatMessageItem } from '../components/ChatBox';
import { extractCitations, type SourceCodeNode } from '../utils/parseCitation';

export interface DemoDocument {
  doc_id: string;
  title: string;
  path: string;
  markdown: string;
  mermaid_diagram: string;
  source_node_ids: string[];
  specs: Array<{ key: string; value: string }>;
}

/**
 * Dữ liệu mẫu đồng bộ với mock-2.1/result_1.json để kiểm thử MarkdownView,
 * khớp source_node_ids và mở CodeViewer qua openCode().
 */
export const DEMO_CODE_MAP: SourceCodeNode[] = [
  {
    node_id: 'node-auth-login',
    name: 'loginHandler',
    file_path: 'server/routes/auth.js',
    start_line: 9,
    end_line: 28,
  },
  {
    node_id: 'node-auth-verify',
    name: 'verifyPassword',
    file_path: 'server/services/authService.js',
    start_line: 15,
    end_line: 32,
  },
  {
    node_id: 'node-jwt-sign',
    name: 'signAccessToken',
    file_path: 'server/utils/jwt.js',
    start_line: 5,
    end_line: 18,
  },
  {
    node_id: 'node-user-profile',
    name: 'getUserProfile',
    file_path: 'server/routes/user.js',
    start_line: 12,
    end_line: 25,
  },
];

export const DEMO_DOCUMENTS: DemoDocument[] = [
  {
    doc_id: 'doc-auth-01',
    title: 'Xác thực người dùng (Authentication)',
    path: 'auth/login.md',
    markdown:
      '# Xác thực người dùng\n\nLuồng đăng nhập xử lý tại `loginHandler` [server/routes/auth.js:9-28], kiểm tra mật khẩu qua `verifyPassword` và cấp JWT bằng `signAccessToken`.',
    mermaid_diagram:
      'sequenceDiagram\n  Client->>AuthRoute: POST /login\n  AuthRoute->>AuthService: verifyPassword()\n  AuthService-->>AuthRoute: ok\n  AuthRoute->>JWT: signAccessToken()',
    source_node_ids: ['node-auth-login', 'node-auth-verify', 'node-jwt-sign'],
    specs: [
      { key: 'endpoint', value: 'POST /api/auth/login' },
      { key: 'auth_type', value: 'JWT Bearer' },
    ],
  },
  {
    doc_id: 'doc-user-02',
    title: 'Hồ sơ người dùng (User Profile)',
    path: 'user/profile.md',
    markdown:
      '# Hồ sơ người dùng\n\nAPI lấy thông tin cá nhân được định nghĩa trong `getUserProfile` [server/routes/user.js:12-25], có kiểm tra token hợp lệ trước khi truy vấn hồ sơ.',
    mermaid_diagram: 'flowchart LR\n  Client --> UserRoute[getUserProfile] --> JWT[verifyToken]',
    source_node_ids: ['node-user-profile', 'node-jwt-sign'],
    specs: [
      { key: 'endpoint', value: 'GET /api/users/me' },
      { key: 'rate_limit', value: '60 req/min' },
    ],
  },
];

export const STATIC_CHAT_PROMPTS: string[] = [
  'Luồng đăng nhập hoạt động như thế nào?',
  'API lấy hồ sơ người dùng nằm ở đâu?',
  'Thanh toán VNPay được xử lý ở file nào?',
];

export const INITIAL_STATIC_MESSAGES: ChatMessageItem[] = [
  {
    id: 'demo-user-1',
    role: 'user',
    content: 'Luồng đăng nhập và cấp JWT được xử lý ở đâu?',
    timestamp: 'Mẫu #1',
  },
  {
    id: 'demo-assistant-1',
    role: 'assistant',
    content:
      'Yêu cầu POST /api/auth/login được tiếp nhận tại `loginHandler` [server/routes/auth.js:9-28]. Hàm này gọi `verifyPassword` [server/services/authService.js:15-32] để kiểm tra mật khẩu, sau đó tạo token qua `signAccessToken` [server/utils/jwt.js:5-18].',
    timestamp: 'Mẫu #1',
  },
  {
    id: 'demo-user-2',
    role: 'user',
    content: 'Hệ thống thanh toán VNPay được cài đặt ở đâu?',
    timestamp: 'Mẫu #2',
  },
  {
    id: 'demo-assistant-2',
    role: 'assistant',
    notFound: true,
    content:
      'Không tìm thấy thông tin về "VNPay" hoặc luồng thanh toán trong bộ tài liệu và code_map hiện có.',
    timestamp: 'Mẫu #2',
  },
];

/**
 * Tạo phản hồi chat tĩnh dựa trên từ khóa trong câu hỏi (chưa nối API thật).
 */
export function buildStaticAssistantReply(question: string): ChatMessageItem {
  const normalized = question.toLowerCase();
  const id = `assistant-${Date.now()}`;

  if (
    normalized.includes('đăng nhập') ||
    normalized.includes('login') ||
    normalized.includes('mật khẩu') ||
    normalized.includes('password') ||
    normalized.includes('jwt') ||
    normalized.includes('auth')
  ) {
    const content =
      'Luồng đăng nhập bắt đầu ở `loginHandler` [server/routes/auth.js:9-28]: kiểm tra email/password đầu vào, xác thực hash qua `verifyPassword` [server/services/authService.js:15-32] và phát hành JWT thông qua `signAccessToken` [server/utils/jwt.js:5-18].';
    return {
      id,
      role: 'assistant',
      content,
      citations: extractCitations(content),
      timestamp: 'Vừa xong',
    };
  }

  if (
    normalized.includes('hồ sơ') ||
    normalized.includes('profile') ||
    normalized.includes('user') ||
    normalized.includes('người dùng')
  ) {
    const content =
      'Endpoint lấy thông tin người dùng (`GET /api/users/me`) được cài đặt trong `getUserProfile` [server/routes/user.js:12-25], trích xuất Bearer token và truy vấn dữ liệu hồ sơ theo `claims.sub`.';
    return {
      id,
      role: 'assistant',
      content,
      citations: extractCitations(content),
      timestamp: 'Vừa xong',
    };
  }

  return {
    id,
    role: 'assistant',
    notFound: true,
    content: `Không tìm thấy dữ liệu liên quan đến "${question.trim()}" trong tài liệu hoặc mã nguồn đã nạp.`,
    timestamp: 'Vừa xong',
  };
}
