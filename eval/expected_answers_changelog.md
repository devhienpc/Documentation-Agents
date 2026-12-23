# Danh sách rà soát & sửa bộ đáp án chuẩn (Tuần 5 — Vân)

- **Repo đối chiếu:** `https://github.com/LeMinhSang2k5/TodoAppCloud`
- **Commit đối chiếu:** `58629bb3d8713716511c1c59263c3f8c86816474`
- **Bản phân tích 2.1 đối chiếu:** `mock-2.1/result_1.json` (188 `code_map` nodes, 189 `documents`)
- **Người thực hiện rà soát:** Vân
- **Người xác nhận (Reviewer):** _(Chờ Hiền / Phúc ký xác nhận sau khi review PR)_

## Tóm tắt kết quả rà soát 25 câu hỏi

- **Tổng số câu kiểm tra:** 25 (10 `single_file`, 8 `multi_file`, 7 `trap`).
- **Số câu bị lệch nội dung câu hỏi (do dùng dữ liệu mẫu cũ `/api/users/me`, `rate_limit`, `auth_type`):** **9 câu** (`q05`, `q07`, `q08`, `q10`, `q13`, `q14`, `q17`, `q18` thay mới/sửa route; `q12` làm rõ yêu cầu nối nhiều file).
- **Số câu bị lệch metadata (`expected_doc_ids` / `expected_node_ids` cũ `doc-auth-01`, `doc-user-02`):** **18/18 câu thường** (`q01`–`q18`) đã được cập nhật đúng `doc_id`, `node_id` và khoảng dòng từ `result_1.json` và mã nguồn thật tại commit `58629bb`.
- **Số câu bẫy (`q19`–`q25`):** **7/7 câu** đã grep toàn bộ `server/` và `src/` tại commit `58629bb` xác nhận không tồn tại (0 kết quả khớp).

## Bảng chi tiết các câu đã sửa

| ID | Loại | Trước khi sửa (Tuần 3–4 mẫu) | Sau khi sửa (Tuần 5 — đối chiếu code 2.1 thật) | Lý do lệch | Trích dẫn chuẩn đã kiểm chứng (`58629bb`) | Trạng thái xác nhận |
|---|---|---|---|---|---|---|
| `q01` | `single_file` | `doc-auth-01`, chưa có `node_id` và số dòng chuẩn | Giữ nguyên câu hỏi; cập nhật `doc_fn_server_routes_auth_post_api_auth_login` | `doc_id` mẫu cũ không tồn tại trong `result_1.json` | `server/routes/auth.js:55-81` | Đã kiểm chứng mã nguồn |
| `q02` | `single_file` | `doc-auth-01`, spec `auth_type` | Giữ nguyên câu hỏi; cập nhật `doc_fn_server_middleware_auth_require_auth` | `doc_id` và spec cũ không khớp dữ liệu 2.1 thật | `server/middleware/auth.js:5-19` | Đã kiểm chứng mã nguồn |
| `q03` | `single_file` | `doc-auth-01` | Giữ nguyên câu hỏi; cập nhật `doc_fn_server_routes_auth_post_api_auth_login` | `doc_id` mẫu cũ không khớp | `server/routes/auth.js:55-81` | Đã kiểm chứng mã nguồn |
| `q04` | `single_file` | `doc-user-02` (kỳ vọng `GET /api/users/me`) | Giữ nguyên câu hỏi; sửa đáp án chuẩn sang `GET /api/settings` | `TodoAppCloud` không có `/api/users/me`, dùng `GET /api/settings` | `server/routes/settings.js:12-23` | Đã kiểm chứng mã nguồn |
| `q05` | `single_file` | *"Giới hạn tần suất gọi API hồ sơ người dùng (rate limit) là bao nhiêu?"* | *"Hàm signToken tạo JWT token với thời hạn hết hạn (expiresIn) là bao lâu?"* | `TodoAppCloud` không có cơ chế `rate_limit` (gây false-negative ở v1/v2) | `server/routes/auth.js:9-11` | Đã sửa & kiểm chứng |
| `q06` | `single_file` | `doc-auth-01`, spec `auth_type` | Giữ nguyên câu hỏi; cập nhật `doc_fn_server_middleware_auth_require_auth` | `doc_id` cũ là dữ liệu mẫu | `server/middleware/auth.js:5-19` | Đã kiểm chứng mã nguồn |
| `q07` | `single_file` | *"Route GET /api/users/me trả về thông tin gì?"* | *"Route GET /api/settings trả về thông tin gì?"* | Route `GET /api/users/me` không tồn tại; route thật là `GET /api/settings` | `server/routes/settings.js:12-23` | Đã sửa & kiểm chứng |
| `q08` | `single_file` | *"API /api/users/me cho phép tối đa bao nhiêu request mỗi phút?"* | *"Endpoint cập nhật thông tin tài khoản hoặc đổi mật khẩu là gì và kiểm tra điều kiện mật khẩu mới như thế nào?"* | Không có `/api/users/me` và không có `rate_limit` | `server/routes/settings.js:51-86` | Đã sửa & kiểm chứng |
| `q09` | `single_file` | `doc-auth-01` | Giữ nguyên câu hỏi; cập nhật `doc_fn_server_routes_auth_post_api_auth_login` | `doc_id` cũ là dữ liệu mẫu | `server/routes/auth.js:55-81` | Đã kiểm chứng mã nguồn |
| `q10` | `single_file` | *"Tài liệu xác thực người dùng định nghĩa auth_type nào?"* | *"Endpoint xuất sao lưu dữ liệu người dùng là gì và trả về những dữ liệu nào?"* | Tài liệu 2.1 thật không có spec key `auth_type` | `server/routes/settings.js:88-110` | Đã sửa & kiểm chứng |
| `q11` | `multi_file` | *"Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile?"* | Bổ sung rõ phần frontend: *"...và frontend tải thông tin đó ở đâu?"*; cập nhật `expected_doc_ids` | Đảm bảo yêu cầu nối 2 file rõ ràng giữa backend và frontend | `server/routes/settings.js:12-23`, `src/hooks/useSettings.js:12-26` | Đã sửa & kiểm chứng |
| `q12` | `multi_file` | *"Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập nào?"* | Làm rõ luồng nhiều file: *"...kiểm tra mật khẩu và xác thực token ở những file nào?"* | Câu cũ chỉ hỏi 1 điểm vào nên v2 chỉ trích 1 file | `server/routes/auth.js:55-81`, `server/models/User.js:20-22`, `server/routes/auth.js:9-11`, `server/middleware/auth.js:5-19` | Đã sửa & kiểm chứng |
| `q13` | `multi_file` | *"API GET /api/users/me có bị giới hạn số request mỗi phút không?"* | *"Khi người dùng gọi API GET /api/settings, hệ thống kiểm tra xác thực và hợp nhất cài đặt mặc định qua những hàm và file nào?"* | Không có `/api/users/me` và không có `rate_limit` | `server/routes/settings.js:12-23`, `server/middleware/auth.js:5-19`, `server/constants/defaultSettings.js:61-71` | Đã sửa & kiểm chứng |
| `q14` | `multi_file` | *"Để gọi /api/users/me cần loại token xác thực gì từ hệ thống auth?"* | *"Frontend lưu JWT token sau khi đăng nhập ở đâu và tự động đính kèm Bearer token vào request gọi backend như thế nào?"* | Route `/api/users/me` không tồn tại | `src/components/auth/AuthGate.jsx:146-159`, `src/api/client.js:43-46`, `src/api/client.js:8-34` | Đã sửa & kiểm chứng |
| `q15` | `multi_file` | `doc-auth-01` | Giữ ý hỏi login + profile/settings; cập nhật 3 `doc_id` và `node_id` thật | Đồng bộ tên nhóm tài khoản/settings theo code thật | `server/routes/auth.js:55-81`, `server/routes/settings.js:12-23`, `server/routes/settings.js:51-86` | Đã kiểm chứng mã nguồn |
| `q16` | `multi_file` | `doc-user-02` | Làm rõ middleware kiểm tra; cập nhật 3 `doc_id` thật | Đảm bảo truy vết đủ `auth.js` -> `middleware/auth.js` -> `settings.js` | `server/routes/auth.js:55-81`, `server/middleware/auth.js:5-19`, `server/routes/settings.js:12-23`, `server/routes/settings.js:51-86` | Đã kiểm chứng mã nguồn |
| `q17` | `multi_file` | *"Khi người dùng đã có JWT Bearer từ login thì rate_limit của /api/users/me là bao nhiêu?"* | *"Luồng tạo mới task đi từ hook frontend đến endpoint backend và kiểm tra xác thực như thế nào?"* | Không có `rate_limit` và `/api/users/me` | `src/hooks/useTasks.js:28-32`, `src/api/client.js:8-34`, `server/routes/tasks.js:20-55`, `server/middleware/auth.js:5-19` | Đã sửa & kiểm chứng |
| `q18` | `multi_file` | *"Cơ chế auth_type của API đăng nhập trước khi truy cập GET /api/users/me là gì?"* | *"Khi người dùng cập nhật thông tin tài khoản hoặc đổi mật khẩu, frontend gọi hàm nào và backend xác thực mật khẩu cũ ở đâu?"* | Không có `auth_type` và `/api/users/me` | `src/hooks/useSettings.js:49-64`, `server/routes/settings.js:51-86`, `server/models/User.js:20-22` | Đã sửa & kiểm chứng |
| `q19`–`q25` | `trap` | 7 câu bẫy (VNPay/Stripe, WebSocket, GraphQL, SMTP OTP, OAuth2 Google/GitHub, Amazon S3, Elasticsearch) | Giữ nguyên 7 câu bẫy | Đã grep toàn bộ mã nguồn `TodoAppCloud@58629bb`, xác nhận 0 kết quả khớp | Không có (`found: false`, `citations: []`) | Đã xác nhận |
