import type { DocumentData, DriftAlert, JobResultData } from '../types/docs';
import type { LibraryProject } from './mockLibraryData';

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

/* ==========================================================================
   Bộ dữ liệu lớn (~26 tài liệu) để kiểm thử cây thư mục dài, tài liệu thiếu
   specs và sơ đồ Mermaid lỗi cú pháp. Chỉ dùng khi mở /docs?demo=large.
   ========================================================================== */

interface LargeDocDef {
  /** Thư mục chứa tài liệu, ví dụ 'modules/server/controllers' */
  dir: string;
  /** Tên tài liệu (không gồm đuôi .md) */
  name: string;
  title: string;
  purpose: string;
  /** Các hàm sẽ sinh thành CodeMapNode và source_node_ids */
  fns: string[];
  /** 'empty' cố tình để specs: [] nhằm kiểm thử trường hợp thiếu Specs */
  specs: 'full' | 'empty';
  /** 'invalid' cố tình để sơ đồ lỗi cú pháp */
  mermaid: 'valid' | 'invalid' | 'none';
  endpoint?: string;
}

const LARGE_DOC_DEFS: LargeDocDef[] = [
  { dir: 'modules/server/routes', name: 'users', title: 'Tài liệu kỹ thuật module người dùng: server/routes/users.js', purpose: 'Khai báo các endpoint quản lý hồ sơ người dùng.', fns: ['GET /users/me', 'PATCH /users/me'], specs: 'full', mermaid: 'valid', endpoint: 'GET /api/users/me' },
  { dir: 'modules/server/routes', name: 'projects', title: 'Tài liệu kỹ thuật module dự án: server/routes/projects.js', purpose: 'Khai báo các endpoint tạo và liệt kê dự án.', fns: ['GET /projects', 'POST /projects'], specs: 'full', mermaid: 'valid', endpoint: 'GET /api/projects' },
  { dir: 'modules/server/controllers', name: 'userController', title: 'Tài liệu kỹ thuật controller người dùng', purpose: 'Xử lý nghiệp vụ hồ sơ, đổi mật khẩu và xóa tài khoản.', fns: ['getProfile', 'updateProfile', 'changePassword', 'deleteAccount', 'listSessions', 'revokeSession'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/server/controllers', name: 'taskController', title: 'Tài liệu kỹ thuật controller công việc', purpose: 'Xử lý tạo, sửa, xóa và lọc công việc.', fns: ['listTasks', 'createTask', 'updateTask', 'removeTask'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/server/controllers', name: 'projectController', title: 'Tài liệu kỹ thuật controller dự án', purpose: 'Xử lý vòng đời dự án và thành viên.', fns: ['listProjects', 'createProject', 'addMember'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/server/controllers', name: 'authController', title: 'Tài liệu kỹ thuật controller xác thực', purpose: 'Xử lý đăng ký, đăng nhập và làm mới token.', fns: ['register', 'login', 'refreshToken'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/server/services', name: 'userService', title: 'Tài liệu kỹ thuật service người dùng', purpose: 'Truy vấn và cập nhật dữ liệu người dùng.', fns: ['findById', 'updateById'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/server/services', name: 'taskService', title: 'Tài liệu kỹ thuật service công việc', purpose: 'Truy vấn công việc theo người dùng và trạng thái.', fns: ['queryTasks', 'saveTask'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/server/services', name: 'tokenService', title: 'Tài liệu kỹ thuật service token', purpose: 'Phát hành và kiểm tra JWT.', fns: ['signAccessToken', 'verifyAccessToken'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/server/services', name: 'emailService', title: 'Tài liệu kỹ thuật service email', purpose: 'Gửi email xác nhận và thông báo.', fns: ['sendWelcomeEmail', 'sendResetEmail'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/server/services', name: 'cacheService', title: 'Tài liệu kỹ thuật service bộ nhớ đệm', purpose: 'Lưu tạm kết quả truy vấn thường dùng.', fns: ['getCached', 'setCached'], specs: 'empty', mermaid: 'none' },
  { dir: 'modules/server/middlewares', name: 'requireAuth', title: 'Tài liệu kỹ thuật middleware xác thực', purpose: 'Chặn request thiếu hoặc sai JWT.', fns: ['requireAuth'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/server/middlewares', name: 'errorHandler', title: 'Tài liệu kỹ thuật middleware xử lý lỗi', purpose: 'Chuẩn hóa phản hồi lỗi. Sơ đồ ở file này cố tình lỗi cú pháp để kiểm thử.', fns: ['handleError'], specs: 'full', mermaid: 'invalid' },
  { dir: 'modules/server/middlewares', name: 'rateLimiter', title: 'Tài liệu kỹ thuật middleware giới hạn tần suất', purpose: 'Giới hạn số request theo IP.', fns: ['limitByIp'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/server/middlewares', name: 'requestLogger', title: 'Tài liệu kỹ thuật middleware ghi log request', purpose: 'Ghi lại phương thức, đường dẫn và thời gian xử lý.', fns: ['logRequest'], specs: 'empty', mermaid: 'none' },
  { dir: 'modules/client/components', name: 'TaskList', title: 'Tài liệu kỹ thuật component danh sách công việc', purpose: 'Hiển thị danh sách công việc theo bộ lọc.', fns: ['TaskList'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/client/components', name: 'TaskItem', title: 'Tài liệu kỹ thuật component một công việc', purpose: 'Hiển thị và đánh dấu hoàn thành một công việc.', fns: ['TaskItem', 'toggleDone'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/client/components', name: 'LoginForm', title: 'Tài liệu kỹ thuật component form đăng nhập', purpose: 'Thu thập gmail, mật khẩu và gọi API đăng nhập.', fns: ['LoginForm', 'handleSubmit'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/client/components', name: 'Sidebar', title: 'Tài liệu kỹ thuật component thanh bên', purpose: 'Điều hướng giữa các màn hình chính.', fns: ['Sidebar'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/client/hooks', name: 'useAuth', title: 'Tài liệu kỹ thuật hook xác thực', purpose: 'Quản lý trạng thái đăng nhập phía client.', fns: ['useAuth', 'logout'], specs: 'full', mermaid: 'valid' },
  { dir: 'modules/client/hooks', name: 'useTasks', title: 'Tài liệu kỹ thuật hook công việc', purpose: 'Tải và đồng bộ danh sách công việc.', fns: ['useTasks'], specs: 'full', mermaid: 'none' },
  { dir: 'modules/client/hooks', name: 'useDebounce', title: 'Tài liệu kỹ thuật hook trì hoãn giá trị', purpose: 'Trì hoãn cập nhật giá trị khi người dùng gõ.', fns: ['useDebounce'], specs: 'empty', mermaid: 'none' },
];

function toSourcePath(dir: string, name: string): string {
  const base = dir.replace(/^modules\//, '');
  const ext = dir.startsWith('modules/client/components') ? 'tsx' : dir.startsWith('modules/client') ? 'ts' : 'js';
  return `${base}/${name}.${ext}`;
}

function toNodeId(filePath: string, fn: string): string {
  return `fn_${filePath.replace(/[^a-zA-Z0-9]+/g, '_')}_${fn.replace(/[^a-zA-Z0-9]+/g, '_')}`;
}

function buildLargeMock(): JobResultData {
  const extraNodes: JobResultData['code_map'] = [];
  const extraDocs: JobResultData['documents'] = [];

  for (const def of LARGE_DOC_DEFS) {
    const filePath = toSourcePath(def.dir, def.name);
    const nodes = def.fns.map((fn, index) => {
      const start = 10 + index * 20;
      return {
        node_id: toNodeId(filePath, fn),
        name: fn,
        file_path: filePath,
        start_line: start,
        end_line: start + 15,
        calls: [] as string[],
      };
    });
    extraNodes.push(...nodes);

    const bullets = nodes
      .map((n) => `- \`${n.name}\` tại [${n.file_path}:${n.start_line}-${n.end_line}].`)
      .join('\n');

    let diagram = '';
    if (def.mermaid === 'valid') {
      const lines = nodes.map((n) => `  ${n.node_id}["${n.name}"]`);
      const edges = nodes.slice(1).map((n, i) => `  ${nodes[i].node_id} --> ${n.node_id}`);
      diagram = [
        '```mermaid',
        'flowchart LR',
        `  Client["Client"] --> ${nodes[0].node_id}`,
        ...lines,
        ...edges,
        '```',
      ].join('\n');
    } else if (def.mermaid === 'invalid') {
      diagram = ['```mermaid', 'flowchart LR', '  A[Bắt đầu --> B{{ Kết thúc', '```'].join('\n');
    }

    const specs =
      def.specs === 'empty'
        ? []
        : [
            { key: 'Mục đích', value: def.purpose },
            ...(def.endpoint ? [{ key: 'Endpoint', value: def.endpoint }] : []),
            { key: 'Tệp nguồn', value: filePath },
            { key: 'Số hàm', value: String(nodes.length) },
          ];

    extraDocs.push({
      doc_id: `doc_${def.dir.replace(/^modules\//, '').replace(/[^a-zA-Z0-9]+/g, '_')}_${def.name}`,
      title: def.title,
      path: `${def.dir}/${def.name}.md`,
      markdown: `## Tổng quan\n\n${def.purpose}\n\n## Hàm chính\n\n${bullets}\n${diagram ? `\n## Luồng xử lý\n\n${diagram}\n` : ''}`,
      source_node_ids: nodes.map((n) => n.node_id),
      specs,
    });
  }

  return {
    ...MOCK_JOB_RESULT,
    job_id: 'job-mock-large',
    code_map: [...MOCK_JOB_RESULT.code_map, ...extraNodes],
    documents: [...MOCK_JOB_RESULT.documents, ...extraDocs],
  };
}

/** Bộ dữ liệu ~26 tài liệu cho kiểm thử (mở /docs?demo=large). */
export const MOCK_LARGE_JOB_RESULT: JobResultData = buildLargeMock();

/**
 * Trả về mã nguồn mẫu cho một file trong bộ dữ liệu lớn:
 * dùng nội dung có sẵn nếu có, nếu không sinh 160 dòng giả có đánh dấu từng hàm.
 */
export function getMockSourceCode(filePath: string): string {
  if (MOCK_SOURCE_FILES[filePath]) {
    return MOCK_SOURCE_FILES[filePath];
  }
  const nodes = MOCK_LARGE_JOB_RESULT.code_map.filter((n) => n.file_path === filePath);
  const lines: string[] = [];
  for (let i = 1; i <= 160; i += 1) {
    const starting = nodes.find((n) => n.start_line === i);
    const ending = nodes.find((n) => n.end_line === i);
    if (starting) {
      lines.push(`export async function ${starting.name.replace(/[^a-zA-Z0-9_]/g, '_')}(req, res) {`);
    } else if (ending) {
      lines.push('}');
    } else {
      lines.push(`  // ${filePath} dòng ${i}`);
    }
  }
  return lines.join('\n');
}

/**
 * Dữ liệu giả cảnh báo Doc-Drift cho 3 tài liệu của TodoAppCloud theo cấu trúc `mock-2.1/result_1.json`
 * (sẵn sàng thay bằng endpoint GET /api/projects/:projectId/drift-alerts).
 */
export const MOCK_DRIFT_ALERTS: DriftAlert[] = [
  {
    docId: 'doc_fn_src_api_client_get_token',
    docPath: 'functions/src/api/client.js/getToken.md',
    isStale: true,
    reason:
      'Commit 7f3a91c4 (main) đã bổ sung kiểm tra hết hạn token trước khi đọc localStorage trong getToken tại src/api/client.js:4-6.',
    detectedAt: '2 giờ trước',
    filePath: 'src/api/client.js',
    startLine: 4,
    endLine: 6,
  },
  {
    docId: 'doc_fn_src_api_client_save_auth',
    docPath: 'functions/src/api/client.js/saveAuth.md',
    isStale: true,
    reason:
      'Hàm saveAuth tại src/api/client.js:43-46 vừa cập nhật lưu thêm trường refreshToken vào localStorage.',
    detectedAt: '5 giờ trước',
    filePath: 'src/api/client.js',
    startLine: 43,
    endLine: 46,
  },
  {
    docId: 'doc_fn_server_routes_auth_post_api_auth_login',
    docPath: 'functions/server/routes/auth.js/POST_api_auth_login.md',
    isStale: true,
    reason:
      'Endpoint POST /api/auth/login tại server/routes/auth.js:55-81 đã cập nhật logic kiểm tra mật khẩu và thông báo lỗi.',
    detectedAt: '1 ngày trước',
    filePath: 'server/routes/auth.js',
    startLine: 55,
    endLine: 81,
  },
];

const MOCK_LARGE_DRIFT_ALERTS: DriftAlert[] = [
  {
    docId: 'doc_server_routes_auth',
    docPath: 'modules/server/routes/auth.md',
    isStale: true,
    reason:
      'Commit 7f3a91c4 (main) đã cập nhật logic kiểm tra mật khẩu trong POST /login tại server/routes/auth.js:55-81.',
    detectedAt: '2 giờ trước',
    filePath: 'server/routes/auth.js',
    startLine: 55,
    endLine: 81,
  },
  {
    docId: 'doc_server_routes_tasks',
    docPath: 'modules/server/routes/tasks.md',
    isStale: true,
    reason:
      'Thay đổi schema phân trang và bộ lọc query trong GET /tasks tại server/routes/tasks.js:10-34.',
    detectedAt: '5 giờ trước',
    filePath: 'server/routes/tasks.js',
    startLine: 10,
    endLine: 34,
  },
  {
    docId: 'doc_server_controllers_userController',
    docPath: 'modules/server/controllers/userController.md',
    isStale: true,
    reason:
      'Hàm updateProfile bổ sung trường avatarUrl chưa được cập nhật vào đặc tả tài liệu.',
    detectedAt: '1 ngày trước',
    filePath: 'server/controllers/userController.js',
    startLine: 30,
    endLine: 45,
  },
];

/**
 * Lấy danh sách cảnh báo Doc-Drift mẫu theo projectId (khớp với staleCount trên LibraryPage).
 * Tự động khớp theo bộ tài liệu đang hiển thị (dữ liệu `mock-2.1/result_1.json` hoặc bộ fallback nội bộ).
 */
export function getMockDriftAlertsForProject(
  projectId?: string,
  documents?: DocumentData[]
): DriftAlert[] {
  if (!projectId || projectId === '1') {
    const hasMock21TodoDocs = documents?.some(
      (doc) =>
        doc.doc_id === 'doc_fn_src_api_client_get_token' ||
        doc.path === 'functions/src/api/client.js/getToken.md'
    );
    if (hasMock21TodoDocs) {
      return MOCK_DRIFT_ALERTS;
    }
    const hasLargeMockDocs = documents?.some(
      (doc) =>
        doc.doc_id === 'doc_server_routes_auth' ||
        doc.path === 'modules/server/routes/auth.md'
    );
    return hasLargeMockDocs ? MOCK_LARGE_DRIFT_ALERTS : MOCK_DRIFT_ALERTS;
  }
  if (projectId === '3') {
    return [
      {
        docId: 'doc_server_routes_auth',
        docPath: 'modules/server/routes/auth.md',
        isStale: true,
        reason: 'Endpoint /login trên gateway vừa bổ sung kiểm tra rate-limit mới.',
        detectedAt: '3 giờ trước',
        filePath: 'server/routes/auth.js',
        startLine: 55,
        endLine: 81,
      },
      {
        docId: 'doc_server_routes_tasks',
        docPath: 'modules/server/routes/tasks.md',
        isStale: true,
        reason: 'Schema phản hồi của GET /tasks thay đổi trường pagination.',
        detectedAt: '6 giờ trước',
        filePath: 'server/routes/tasks.js',
        startLine: 10,
        endLine: 34,
      },
      {
        docId: 'doc_server_routes_users',
        docPath: 'modules/server/routes/users.md',
        isStale: true,
        reason: 'PATCH /users/me bổ sung validate số điện thoại ở middleware.',
        detectedAt: '1 ngày trước',
        filePath: 'server/routes/users.js',
        startLine: 10,
        endLine: 25,
      },
      {
        docId: 'doc_server_controllers_order',
        docPath: 'modules/server/routes/projects.md',
        isStale: true,
        reason: 'POST /projects cập nhật payload trạng thái đơn hàng.',
        detectedAt: '1 ngày trước',
        filePath: 'server/routes/projects.js',
        startLine: 10,
        endLine: 25,
      },
      {
        docId: 'doc_server_middlewares_rateLimiter',
        docPath: 'modules/server/middlewares/rateLimiter.md',
        isStale: true,
        reason: 'Ngưỡng giới hạn request từ IP thay đổi từ 60 lên 120 req/phút.',
        detectedAt: '2 ngày trước',
        filePath: 'server/middlewares/rateLimiter.js',
        startLine: 10,
        endLine: 25,
      },
    ];
  }
  return [];
}

/**
 * Tạo dữ liệu tài liệu mẫu đầy đủ, đồng bộ 100% metadata (repo, branch, commit_sha)
 * của dự án được chọn từ LibraryPage.
 */
export function buildMockJobResultForProject(project: LibraryProject): JobResultData {
  const base =
    project.projectId === '1' || project.projectId === '3'
      ? MOCK_LARGE_JOB_RESULT
      : MOCK_JOB_RESULT;
  return {
    ...base,
    job_id: `job-project-${project.projectId}`,
    status: 'done',
    commit_sha: project.commitSha,
    repo_url: project.repoUrl,
    branch: project.branch,
  };
}
