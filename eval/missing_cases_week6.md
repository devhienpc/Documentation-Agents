# Tuần 6 — Rà soát bộ dữ liệu đánh giá cũ & Danh sách phần còn thiếu

- **Phụ trách rà soát:** Vân
- **Nguồn đối chiếu:**
  - `eval/questions.json` (25 câu hỏi cũ)
  - `eval/expected_answers.json` (đáp án chuẩn đối chiếu `TodoAppCloud@58629bb3d8713716511c1c59263c3f8c86816474`)
  - `eval/results_v3.md` (kết quả chạy Chat v1/v2/v3 Tuần 5)
  - `eval/drift_cases.json`, `eval/drift_cases_dev.json`, `eval/drift_cases_test.json` (10 ca Drift cũ)
  - `mock-2.1/result_1.json` (41 file mã nguồn thực tế trong `TodoAppCloud`)

---

## 1. Bảng tổng hợp hiện trạng & phần còn thiếu theo mục tiêu Tuần 6

| Hạng mục | Hiện có (bộ cũ) | Cần bổ sung (Tuần 6) | Tổng mục tiêu sau bổ sung | Ghi chú hiện trạng |
|---|---:|---:|---:|---|
| **Câu hỏi đơn (1 file)** | 10 (`q01`–`q10`) | **+5** | **15** | 10/10 câu cũ chỉ xoay quanh `auth.js`, `middleware/auth.js`, `settings.js`; Chat v3 đạt 8/10 (trượt `q04`, `q08`). |
| **Câu hỏi đa file (2–3 file)** | 8 (`q11`–`q18`) | **+12** | **20** | 7/8 câu cũ tập trung vào `auth`/`settings`, chỉ có 1 câu (`q17`) về `tasks`; Chat v3 đạt 5/8 (trượt `q11`, `q14`, `q16`). |
| **Câu hỏi bẫy (`found: false`)** | 7 (`q19`–`q25`) | **+3** | **10** | Chat v3 đạt 7/7 (100%), nhưng chủ yếu là tích hợp ngoài dễ nhận diện (VNPay, S3, GraphQL...); cần thêm câu bẫy "gần giống tính năng thật" của TodoApp. |
| **Ca Doc-Drift (commits)** | 10 (`D01`–`D10`) | **+15** | **25** | 8/10 ca cũ (`D01`–`D08`) chỉ sửa đúng 1 file `server/routes/auth.js`; `D09`–`D10` là `no_change`; 10/10 đang `review_status: pending`. |

---

## 2. Rà soát chi tiết 25 câu hỏi cũ (`eval/questions.json`)

### 2.1. Phân bố theo loại và độ phủ module

| Loại câu hỏi | ID | Số lượng | Các file được phủ | Kết quả Chat v3 (`results_v3.md`) |
|---|---|---:|---|---|
| `single_file` | `q01`–`q10` | 10 | `server/routes/auth.js` (4), `server/middleware/auth.js` (2), `server/routes/settings.js` (4) | **8/10 (80.0%)** — sai `q04`, `q08` |
| `multi_file` | `q11`–`q18` | 8 | `auth.js`, `middleware/auth.js`, `User.js`, `settings.js`, `defaultSettings.js`, `tasks.js`, `client.js`, `AuthGate.jsx`, `useSettings.js`, `useTasks.js` | **5/8 (62.5%)** — sai `q11`, `q14`, `q16` |
| `trap` | `q19`–`q25` | 7 | Không tồn tại trong repo (VNPay/Stripe, WebSocket, GraphQL, SMTP OTP, OAuth2, S3, Elasticsearch) | **7/7 (100.0%)** |

### 2.2. Khoảng trống phát hiện được ở bộ câu hỏi cũ
1. **Lệch nặng về `auth` và `settings`:** Các module cốt lõi của `TodoAppCloud` hoàn toàn chưa được kiểm thử ở câu đơn lẫn phần lớn câu đa file:
   - Backend: `server/routes/projects.js`, `server/routes/folders.js`, `server/routes/tasks.js` (mới có 1 câu tạo task), `server/index.js`.
   - Frontend: `src/hooks/useProjects.js`, `src/hooks/useFolders.js`, `src/components/modals/ShareProjectModal.jsx`, `src/components/modals/ProjectModal.jsx`, `src/components/modals/FolderModal.jsx`, `src/components/views/BoardView.jsx`, `src/components/views/CalendarView.jsx`, `src/components/insights/InsightsPanel.jsx`, `src/utils/dates.js`.
2. **Câu đa file (8 câu) còn ít so với yêu cầu đánh giá khả năng truy vết 2–3 file:** Cần mở rộng thêm **12 câu** để đo chắc chắn vòng lặp 5 bước gọi tool + 2 vòng `CitationVerifier` trên chỉ mục Gemini Embedding mới.
3. **Câu bẫy (7 câu) chưa có ca "bẫy gần" (near-miss):** Chưa có câu hỏi về tính năng nghe rất hợp lý với một Todo App (nhưng không có trong code) như recurring tasks tự động bằng cron, push notification/FCM, hay phân quyền RBAC admin/editor trong `ShareProjectModal`.

---

## 3. Rà soát chi tiết 10 ca Doc-Drift cũ (`eval/drift_cases.json`)

### 3.1. Phân bố nhãn & tập dev/test hiện có

| Nhãn (`label`) | Số lượng hiện có | Danh sách ca | Tập `dev` (`drift_cases_dev.json`) | Tập `test` (`drift_cases_test.json`) | File bị sửa |
|---|---:|---|---|---|---|
| `major_drift` | 4 | `D01`, `D02`, `D03`, `D04` | `D01`, `D03` | `D02`, `D04` | 100% là `server/routes/auth.js` |
| `minor` | 4 | `D05`, `D06`, `D07`, `D08` | `D05`, `D07` | `D06`, `D08` | 100% là `server/routes/auth.js` |
| `no_change` | 2 | `D09`, `D10` | `D09` | `D10` | `eval-note.txt`, `README.md` |
| **Tổng** | **10** | `D01`–`D10` | **5** | **5** | **Chỉ có 1 file code (`auth.js`)** |

### 3.2. Khoảng trống phát hiện được ở bộ Drift cũ
1. **Thiếu đa dạng file/module:** 8/8 ca sửa code (`D01`–`D08`) đều nằm trong `server/routes/auth.js` và chỉ ảnh hưởng `doc_module_feature_auth`. Chưa có ca nào trên `tasks.js`, `projects.js`, `folders.js`, `settings.js`, `middleware/auth.js`, `User.js`, hay frontend (`client.js`, hooks).
2. **Chưa có ca sửa đa file trong cùng 1 commit:** Chưa kiểm thử tình huống 1 commit sửa đồng thời 2–3 file (ví dụ sửa API backend + hook frontend, hoặc sửa `defaultSettings.js` + `settings.js`) gây ảnh hưởng nhiều `doc_id`.
3. **Chưa có ca ranh giới (borderline) giữa `major_drift` và `minor`:** Ví dụ đổi giá trị mặc định trong `defaultSettings.js`, thêm field mới vào response JSON, đổi điều kiện lọc query, hoặc sửa logic xử lý lỗi.
4. **Trạng thái duyệt nhãn:** Toàn bộ 10/10 ca cũ đều đang có `"review_status": "pending"` và chỉ có 1 người gắn nhãn (`NhuPhuc205`), cần rà soát chéo khi chốt bộ 25 ca.

---

## 4. Danh sách phần còn thiếu cần bổ sung (Tuần 6)

### 4.1. Thiếu 5 câu hỏi đơn (1 file) -> `q26`–`q30`

| Mã đề xuất | Module / File mục tiêu | Nội dung câu hỏi cần soạn |
|---|---|---|
| `q26` | `server/routes/projects.js` | Endpoint tạo mới hoặc chia sẻ dự án (project) hoạt động như thế nào và kiểm tra quyền/đầu vào gì? |
| `q27` | `server/routes/folders.js` | Hệ thống cung cấp những endpoint nào để tạo/cập nhật/xóa thư mục (folder)? |
| `q28` | `server/routes/tasks.js` | Endpoint cập nhật trạng thái hoàn thành hoặc xóa task kiểm tra quyền sở hữu người dùng như thế nào? |
| `q29` | `server/index.js` | Server Express khởi tạo middleware (CORS, JSON parser) và mount các nhóm route API nào? |
| `q30` | `src/utils/dates.js` | Các hàm tiện ích xử lý ngày (hôm nay, sắp tới, quá hạn) trong `dates.js` được định nghĩa như thế nào? |

### 4.2. Thiếu 12 câu hỏi đa file (2–3 file) -> `q31`–`q42`

| Mã đề xuất | Số file | Chuỗi file liên kết mục tiêu | Luồng cần kiểm thử |
|---|---:|---|---|
| `q31` | 3 | `src/hooks/useProjects.js` -> `src/api/client.js` -> `server/routes/projects.js` | Luồng tạo mới dự án từ frontend hook tới API backend |
| `q32` | 3 | `src/components/modals/ShareProjectModal.jsx` -> `src/hooks/useProjects.js` -> `server/routes/projects.js` | Luồng chia sẻ dự án cho người dùng khác |
| `q33` | 3 | `src/hooks/useFolders.js` -> `src/api/client.js` -> `server/routes/folders.js` | Luồng tạo/đổi tên/xóa thư mục từ frontend xuống backend |
| `q34` | 3 | `src/hooks/useTasks.js` -> `server/routes/tasks.js` -> `server/middleware/auth.js` | Luồng cập nhật hoặc đánh dấu hoàn thành task có xác thực JWT |
| `q35` | 2–3 | `src/components/common/AddTaskInline.jsx` -> `src/App.jsx` -> `src/hooks/useTasks.js` | Luồng thêm nhanh task trực tiếp từ giao diện inline |
| `q36` | 3 | `src/components/views/BoardView.jsx` -> `src/components/board/BoardCard.jsx` -> `src/hooks/useTasks.js` | Luồng hiển thị và thao tác task trên bảng Kanban (BoardView) |
| `q37` | 2–3 | `src/components/views/CalendarView.jsx` -> `src/utils/dates.js` -> `src/hooks/useTasks.js` | Luồng gom nhóm và hiển thị task theo ngày trên lịch |
| `q38` | 2–3 | `src/components/views/TodayView.jsx` + `src/components/views/UpcomingView.jsx` -> `src/utils/dates.js` | Cách lọc task "Hôm nay" và "Sắp tới" dựa trên hàm ngày |
| `q39` | 3 | `src/components/modals/SettingsModal.jsx` -> `src/hooks/useSettings.js` -> `server/routes/settings.js` | Luồng thay đổi cài đặt giao diện/tùy chọn và lưu lên server |
| `q40` | 3 | `src/components/auth/AuthGate.jsx` -> `src/api/client.js` -> `server/routes/auth.js` | Luồng đăng ký tài khoản mới (`POST /api/auth/register`) từ UI tới backend |
| `q41` | 2–3 | `src/components/insights/InsightsPanel.jsx` -> `src/App.jsx` -> `src/utils/dates.js` | Cách tính toán và hiển thị thống kê tiến độ công việc |
| `q42` | 3 | `src/components/layout/Sidebar.jsx` -> `src/components/modals/ProjectModal.jsx` -> `src/hooks/useProjects.js` | Luồng mở modal và quản lý danh sách dự án/thư mục từ thanh bên |

### 4.3. Thiếu 3 câu hỏi bẫy (`found: false`) -> `q43`–`q45`

| Mã đề xuất | Loại bẫy | Nội dung câu hỏi bẫy đề xuất (cần grep xác nhận không có trong `TodoAppCloud@58629bb`) |
|---|---|---|
| `q43` | Bẫy gần (Todo domain) | Cơ chế đồng bộ hai chiều với Google Calendar (webhook/OAuth token refresh) được cài đặt ở file nào? |
| `q44` | Bẫy gần (Notification) | Hệ thống gửi thông báo đẩy Firebase Cloud Messaging (FCM) khi task sắp đến hạn ở đâu? |
| `q45` | Bẫy gần (Auth/Security) | Cơ chế làm mới token bằng Refresh Token rotation (`POST /api/auth/refresh`) được xử lý ở hàm nào? |

### 4.4. Thiếu 15 commits / ca Doc-Drift -> `D11`–`D25`

Phân bổ đề xuất cho 15 ca mới (để cân bằng nhãn trên tổng 25 ca: **11 `major_drift`**, **9 `minor`**, **5 `no_change`**):

- **+7 ca `major_drift` (`D11`–`D17`):**
  1. `D11` — `server/routes/tasks.js`: Thay đổi validation khi tạo task (ví dụ bắt buộc `dueDate` hoặc giới hạn độ dài `title`).
  2. `D12` — `server/routes/tasks.js`: Đổi HTTP status code hoặc cấu trúc JSON response của `GET /api/tasks` / `DELETE /api/tasks/:id`.
  3. `D13` — `server/routes/projects.js`: Thêm hoặc đổi điều kiện phân quyền khi chia sẻ/xóa project.
  4. `D14` — `server/routes/folders.js`: Thay đổi hành vi khi xóa folder (ví dụ xóa luôn project con hoặc đổi sang gán `folderId = null`).
  5. `D15` — `server/routes/settings.js` + `server/constants/defaultSettings.js` *(đa file)*: Thay đổi giá trị cài đặt mặc định và trường trả về của `GET /api/settings`.
  6. `D16` — `server/middleware/auth.js`: Đổi tên header xác thực hoặc cách xử lý token hết hạn (trả mã lỗi/body khác).
  7. `D17` — `server/routes/settings.js`: Thay đổi ràng buộc đổi mật khẩu (`newPassword.length >= 10` hoặc bỏ kiểm tra `currentPassword`).
- **+5 ca `minor` (`D18`–`D22`):**
  8. `D18` — `server/routes/tasks.js`: Đổi tên biến cục bộ / tách hàm helper nội bộ không đổi hành vi API.
  9. `D19` — `server/routes/projects.js`: Thêm log debug (`console.debug`) hoặc JSDoc comment.
  10. `D20` — `server/routes/folders.js`: Format lại mã nguồn / sắp xếp lại `import`.
  11. `D21` — `server/constants/defaultSettings.js`: Thêm chú thích giải thích các hằng số mặc định mà không đổi giá trị.
  12. `D22` — `src/api/client.js`: Tái cấu trúc biến tạm trong `request()` giữ nguyên header `Authorization: Bearer` và logic xử lý lỗi.
- **+3 ca `no_change` (`D23`–`D25`):**
  13. `D23` — `.gitignore`: Thêm mẫu ignore file tạm/log.
  14. `D24` — `package.json` (hoặc script dev không ảnh hưởng runtime API): Cập nhật trường `description` / `keywords`.
  15. `D25` — `docs/` hoặc file ghi chú `.md`: Sửa lỗi chính tả tài liệu hướng dẫn cài đặt cục bộ.

---

## 5. Bước tiếp theo sau khi có chỉ mục Gemini Embedding mới (phối hợp Vy & Phúc)

1. Bổ sung 20 câu hỏi mới (`q26`–`q45`) vào `eval/questions.json` và đối chiếu trực tiếp mã nguồn `TodoAppCloud@58629bb` để cập nhật `eval/expected_answers.json`.
2. Phối hợp với Phúc tạo 15 commit/patch (`D11`–`D25`) trên fork `TodoAppCloud`, cập nhật `eval/drift_cases.json` và chia đều lại `dev`/`test` (kèm review chéo chuyển `review_status` sang `approved`).
3. Chạy kiểm thử vòng lặp 5 bước gọi tool + 2 vòng `CitationVerifier` trên chỉ mục Gemini Embedding mới cùng Vy.
