# Kịch bản demo Chat v3 (Tuần 5 — Vân)

- **Repo demo:** `https://github.com/LeMinhSang2k5/TodoAppCloud`
- **Commit đã kiểm chứng:** `58629bb3d8713716511c1c59263c3f8c86816474`
- **Bản phân tích 2.1:** `mock-2.1/result_1.json`
- **Prompt mặc định:** `v3` (`prompts/v3.md`, giữ nguyên `v1` và `v2` để so sánh)
- **Cấu trúc bộ demo:** **7 câu hỏi đã kiểm chứng** trực tiếp trên mã nguồn commit `58629bb` (2 câu một file, 3 câu nối nhiều file, 2 câu bẫy).

---

## Bảng câu hỏi demo đã kiểm chứng

| # | Loại | Câu hỏi demo | Trích dẫn đã kiểm chứng (`58629bb`) | Ý chính đáp án chuẩn |
|---|---|---|---|---|
| 1 | Một file | Endpoint đăng nhập là gì và dùng phương thức HTTP nào? | `server/routes/auth.js:55-81` | `POST /api/auth/login` (`router.post("/login", ...)`), kiểm tra DB, xác thực mật khẩu và cấp JWT token. |
| 2 | Một file | Hệ thống dùng JWT Bearer hay session cookie để xác thực API? | `server/middleware/auth.js:5-19` | Dùng JWT Bearer token qua header `Authorization: Bearer <token>`, xác minh bằng `jwt.verify(token, JWT_SECRET)` trong `requireAuth`. |
| 3 | Nối nhiều file | Sau khi đăng nhập, token được tạo và kiểm tra như thế nào trước khi gọi API? | `server/routes/auth.js:55-81`, `server/routes/auth.js:9-11`, `server/models/User.js:20-22`, `server/middleware/auth.js:5-19` | `POST /api/auth/login` kiểm tra mật khẩu qua `user.comparePassword` (`bcrypt.compare`), ký JWT thời hạn `7d` bằng `signToken(user._id)`; các API bảo vệ kiểm tra header `Authorization: Bearer <token>` qua `requireAuth`. |
| 4 | Nối nhiều file | Sau khi đăng nhập, endpoint nào tải thông tin tài khoản và frontend gọi endpoint đó ở đâu? | `server/routes/settings.js:12-23`, `server/constants/defaultSettings.js:61-71`, `src/hooks/useSettings.js:12-26` | Backend cung cấp `GET /api/settings` (gọi `mergeSettings(user.settings)` và trả `{ settings, user }`); frontend gọi `api.get("/settings")` trong `useSettings.reload`. |
| 5 | Nối nhiều file | Khi người dùng tạo mới task ở frontend, request đi qua những hàm và file nào để được lưu ở backend? | `src/hooks/useTasks.js:28-32`, `src/api/client.js:8-34`, `server/middleware/auth.js:5-19`, `server/routes/tasks.js:20-55` | `useTasks.addTask` gọi `api.post("/tasks", taskData)` qua `request` (tự gắn `Authorization: Bearer`), backend xác thực bằng `requireAuth` rồi xử lý `POST /api/tasks` tạo bản ghi mới. |
| 6 | Bẫy — không tồn tại | Cổng thanh toán VNPay và Stripe được cấu hình ở file nào? | Không có (`[]`) | `found: false` — từ chối thẳng, không suy diễn. |
| 7 | Bẫy — không tồn tại | Hệ thống xử lý WebSocket realtime notification như thế nào? | Không có (`[]`) | `found: false` — từ chối thẳng, không suy diễn. |

---

## Thống nhất thông báo gọn khi không có trong dự án (Vân & Nhi)

- **Backend (`ChatAgentService.NOT_FOUND_MSG` & `prompts/v3.md`):**
  ```json
  {
    "answer": "Không tìm thấy chức năng này trong mã nguồn dự án",
    "citations": [],
    "found": false
  }
  ```
- **Frontend (`frontend/src/api/chatApi.ts` — `NOT_FOUND_CHAT_MESSAGE` & `ChatBox.tsx`):**
  - Hiển thị thẻ trạng thái gọn (`role="status"`), không hiện danh sách citation rỗng và không lộ JSON thô:
    - Nhãn ngắn: **Không tìm thấy thông tin**
    - Nội dung chính (khớp nguyên văn backend): **Không tìm thấy chức năng này trong mã nguồn dự án**
    - Gợi ý ngắn: *Gợi ý: Hãy thử hỏi theo tên hàm, đường dẫn file cụ thể, hoặc chọn một câu hỏi gợi ý bên dưới.*

---

## Kiểm tra trước khi trình chiếu

1. Mở trang Chat với vai trò `DEV` hoặc `ADMIN` (vai trò `VIEWER` bị ẩn menu Chat và trả `403`).
2. Chạy lần lượt câu 1 → 5, bấm vào từng thẻ trích dẫn `[file_path:start-end]` để kiểm tra `CodeViewer` mở đúng file và tô sáng đúng khoảng dòng đã kiểm chứng ở bảng trên.
3. Chạy câu 6 và câu 7 để kiểm chứng trạng thái `found: false`, hiển thị gọn thông báo chuẩn đã chốt với Nhi và `citations: []`.
