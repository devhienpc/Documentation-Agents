import type { JobResultData } from '../types/docs';

/**
 * Dữ liệu mẫu bám sát cấu trúc JSON của Nhóm 2.1 để hiển thị giao diện
 * khi backend chưa chạy hoặc chưa có dữ liệu phân tích.
 */
export const MOCK_JOB_RESULT: JobResultData = {
  job_id: 'job-mock-001',
  status: 'done',
  commit_sha: 'e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd',
  repo_url: 'https://github.com/LeMinhSang2k5/TodoAppCloud',
  branch: 'main',
  code_map: [
    {
      node_id: 'fn_server_routes_auth_signToken',
      name: 'signToken',
      file_path: 'server/routes/auth.js',
      start_line: 9,
      end_line: 11,
      calls: [],
    },
    {
      node_id: 'fn_server_routes_auth_ensureDatabaseReady',
      name: 'ensureDatabaseReady',
      file_path: 'server/routes/auth.js',
      start_line: 13,
      end_line: 19,
      calls: [],
    },
    {
      node_id: 'fn_server_routes_auth_post_register',
      name: 'POST /register',
      file_path: 'server/routes/auth.js',
      start_line: 22,
      end_line: 52,
      calls: [
        'fn_server_routes_auth_ensureDatabaseReady',
        'fn_server_routes_auth_signToken',
      ],
    },
    {
      node_id: 'fn_server_routes_auth_post_login',
      name: 'POST /login',
      file_path: 'server/routes/auth.js',
      start_line: 55,
      end_line: 81,
      calls: [
        'fn_server_routes_auth_ensureDatabaseReady',
        'fn_server_routes_auth_signToken',
      ],
    },
    {
      node_id: 'fn_server_routes_tasks_get_all',
      name: 'GET /tasks',
      file_path: 'server/routes/tasks.js',
      start_line: 10,
      end_line: 34,
      calls: [],
    },
    {
      node_id: 'fn_server_routes_settings_update',
      name: 'PUT /settings',
      file_path: 'server/routes/settings.js',
      start_line: 14,
      end_line: 42,
      calls: [],
    },
  ],
  documents: [
    {
      doc_id: 'doc_overview',
      title: 'Tổng quan kiến trúc hệ thống TodoAppCloud',
      path: 'overview.md',
      markdown: `# Tổng quan kiến trúc hệ thống

Hệ thống **TodoAppCloud** được tổ chức theo mô hình REST API với Express và MongoDB. Tài liệu này tóm tắt luồng gọi giữa các nhóm endpoint chính.

## Luồng điều phối xác thực & nghiệp vụ

Bấm vào các khối có gắn mã \`node_id\` bên dưới để mở trực tiếp đoạn mã nguồn tương ứng:

\`\`\`mermaid
flowchart LR
  fn_server_routes_auth_post_login["POST /login"] --> fn_server_routes_auth_ensureDatabaseReady["ensureDatabaseReady"]
  fn_server_routes_auth_post_login --> fn_server_routes_auth_signToken["signToken"]
  fn_server_routes_auth_post_register["POST /register"] --> fn_server_routes_auth_ensureDatabaseReady
  fn_server_routes_auth_post_register --> fn_server_routes_auth_signToken
  fn_server_routes_tasks_get_all["GET /tasks"] --> fn_server_routes_settings_update["PUT /settings"]
\`\`\`

## Điểm vào chính

- Đăng nhập người dùng: [server/routes/auth.js:55-81]
- Đăng ký tài khoản mới: [server/routes/auth.js:22-52]
- Lấy danh sách công việc: [server/routes/tasks.js:10-34]
`,
      source_node_ids: [
        'fn_server_routes_auth_post_login',
        'fn_server_routes_auth_post_register',
        'fn_server_routes_tasks_get_all',
        'fn_server_routes_settings_update',
      ],
      specs: [
        { key: 'Kiến trúc tổng thể', value: 'Express REST API + MongoDB (Mongoose) + JWT Auth' },
        { key: 'Điểm vào API', value: '/api/auth, /api/tasks, /api/settings' },
        { key: 'Cơ chế xác thực', value: 'JWT Bearer Token (hạn 7 ngày)' },
        { key: 'Trạng thái DB', value: 'Kiểm tra kết nối qua ensureDatabaseReady()' },
      ],
    },
    {
      doc_id: 'doc_server_routes_auth',
      title: 'Tài liệu kỹ thuật module xác thực: server/routes/auth.js',
      path: 'modules/server/routes/auth.md',
      markdown: `## Chi tiết Endpoint POST /login

- Kiểm tra kết nối MongoDB thông qua \`ensureDatabaseReady(res)\` (trả về HTTP 503 nếu chưa kết nối) tại [server/routes/auth.js:13-19].
- Chuẩn hóa \`gmail\`, tìm user và đối chiếu mật khẩu qua \`user.comparePassword(password)\` tại [server/routes/auth.js:55-81].
- Phát hành JWT token qua \`signToken(user._id)\` tại [server/routes/auth.js:9-11] và trả về HTTP 200.

## Sơ đồ luồng đăng ký & đăng nhập

\`\`\`mermaid
flowchart TD
  ReqReg["POST /register (ReqReg)"] --> CheckDB["Kiểm tra MongoDB"]
  CheckDB --> SaveUser["Lưu User mới"]
  SaveUser --> IssueJWT["Trả về JWT Token"]
\`\`\`

## Xử lý lỗi

- Thiếu email hoặc mật khẩu: trả về \`HTTP 400\`.
- Trùng email khi đăng ký: trả về \`HTTP 409\`.
- Sai thông tin đăng nhập: trả về \`HTTP 401\`.
- Cơ sở dữ liệu chưa sẵn sàng: trả về \`HTTP 503\`.
`,
      source_node_ids: [
        'fn_server_routes_auth_signToken',
        'fn_server_routes_auth_ensureDatabaseReady',
        'fn_server_routes_auth_post_register',
        'fn_server_routes_auth_post_login',
      ],
      specs: [
        {
          key: 'Mục đích & Vai trò',
          value: 'Express API xử lý đăng ký (POST /register) và đăng nhập (POST /login), kiểm tra MongoDB và cấp JWT token.',
        },
        {
          key: 'Inputs / Outputs',
          value: 'fullName, gmail, password → HTTP 201, 200, 400, 401, 409, 503, 500.',
        },
        {
          key: 'Đặc tả hàm',
          value: 'signToken (7d), ensureDatabaseReady, POST /register, POST /login.',
        },
        {
          key: 'Luồng gọi hàm',
          value: 'POST /login gọi ensureDatabaseReady, comparePassword, signToken.',
        },
        {
          key: 'Kiểm tra & Lỗi',
          value: 'Validate rỗng (400), trùng email (409), sai mật khẩu (401), try/catch (500).',
        },
      ],
    },
    {
      doc_id: 'doc_server_routes_settings',
      title: 'Tài liệu kỹ thuật module cấu hình: server/routes/settings.js',
      path: 'modules/server/routes/settings.md',
      markdown: `## Cập nhật cài đặt người dùng

Endpoint \`PUT /settings\` cập nhật tùy chọn giao diện và thông báo cho người dùng hiện tại tại [server/routes/settings.js:14-42].

- Xác thực JWT trước khi ghi dữ liệu.
- Trả về cấu hình mới nhất sau khi cập nhật thành công.
`,
      source_node_ids: ['fn_server_routes_settings_update'],
      specs: [
        { key: 'Mục đích', value: 'Quản lý cấu hình cá nhân hóa của người dùng.' },
        { key: 'Endpoint', value: 'PUT /api/settings' },
        { key: 'Yêu cầu xác thực', value: 'Bắt buộc JWT hợp lệ' },
      ],
    },
    {
      doc_id: 'doc_server_routes_tasks',
      title: 'Tài liệu kỹ thuật module công việc: server/routes/tasks.js',
      path: 'modules/server/routes/tasks.md',
      markdown: `## Truy vấn danh sách công việc

Endpoint \`GET /tasks\` truy vấn toàn bộ công việc thuộc về người dùng đã đăng nhập tại [server/routes/tasks.js:10-34].

- Hỗ trợ lọc theo trạng thái hoàn thành.
- Sắp xếp theo thời gian cập nhật gần nhất.
`,
      source_node_ids: ['fn_server_routes_tasks_get_all'],
      specs: [
        { key: 'Mục đích', value: 'Cung cấp danh sách công việc theo người dùng.' },
        { key: 'Endpoint', value: 'GET /api/tasks' },
        { key: 'Mã phản hồi', value: 'HTTP 200, 401, 500' },
      ],
    },
  ],
};

/**
 * Mã nguồn mẫu hiển thị trong CodeViewer khi chạy độc lập chưa nối backend tải source.
 */
export const MOCK_SOURCE_FILES: Record<string, string> = {
  'server/routes/auth.js': `const express = require('express');
const jwt = require('jsonwebtoken');
const mongoose = require('mongoose');
const User = require('../models/User');

const router = express.Router();
const JWT_SECRET = process.env.JWT_SECRET || 'dev-secret';

function signToken(userId) {
  return jwt.sign({ id: userId }, JWT_SECRET, { expiresIn: '7d' });
}

function ensureDatabaseReady(res) {
  if (mongoose.connection.readyState !== 1) {
    res.status(503).json({ message: 'Database unavailable' });
    return false;
  }
  return true;
}

// POST /register
router.post('/register', async (req, res) => {
  try {
    if (!ensureDatabaseReady(res)) return;
    const { fullName, gmail, email, password } = req.body;
    const normalizedEmail = (gmail || email || '').trim().toLowerCase();
    if (!fullName || !normalizedEmail || !password) {
      return res.status(400).json({ message: 'Missing required fields' });
    }
    const existing = await User.findOne({ gmail: normalizedEmail });
    if (existing) {
      return res.status(409).json({ message: 'Email already exists' });
    }
    const user = await User.create({
      fullName: fullName.trim(),
      gmail: normalizedEmail,
      password,
    });
    const token = signToken(user._id);
    return res.status(201).json({
      token,
      user: {
        id: user._id,
        fullName: user.fullName,
        gmail: user.gmail,
      },
    });
  } catch (err) {
    return res.status(500).json({ message: err.message });
  }
});

// POST /login
router.post('/login', async (req, res) => {
  try {
    if (!ensureDatabaseReady(res)) return;
    const { gmail, email, password } = req.body;
    const normalizedEmail = (gmail || email || '').trim().toLowerCase();
    if (!normalizedEmail || !password) {
      return res.status(400).json({ message: 'Email & password required' });
    }
    const user = await User.findOne({ gmail: normalizedEmail });
    if (!user || !(await user.comparePassword(password))) {
      return res.status(401).json({ message: 'Invalid gmail or password' });
    }
    const token = signToken(user._id);
    return res.status(200).json({ token, user });
  } catch (err) {
    return res.status(500).json({ message: err.message });
  }
});

module.exports = router;`,
  'server/routes/tasks.js': `const express = require('express');
const Task = require('../models/Task');
const requireAuth = require('../middleware/requireAuth');

const router = express.Router();

router.use(requireAuth);

// GET /tasks
router.get('/', async (req, res) => {
  try {
    const filter = { userId: req.user.id };
    if (req.query.completed !== undefined) {
      filter.completed = req.query.completed === 'true';
    }
    const tasks = await Task.find(filter).sort({ updatedAt: -1 });
    return res.status(200).json({ tasks });
  } catch (err) {
    return res.status(500).json({ message: err.message });
  }
});

module.exports = router;`,
  'server/routes/settings.js': `const express = require('express');
const User = require('../models/User');
const requireAuth = require('../middleware/requireAuth');

const router = express.Router();

router.use(requireAuth);

// PUT /settings
router.put('/', async (req, res) => {
  try {
    const { theme, notifications } = req.body;
    const updated = await User.findByIdAndUpdate(
      req.user.id,
      { $set: { 'settings.theme': theme, 'settings.notifications': notifications } },
      { new: true }
    );
    return res.status(200).json({ settings: updated?.settings ?? {} });
  } catch (err) {
    return res.status(500).json({ message: err.message });
  }
});

module.exports = router;`,
};
