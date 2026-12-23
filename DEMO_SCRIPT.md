# Kịch bản Demo Giao diện & Dữ liệu Dự phòng (`docs-portal`)

Tài liệu này hướng dẫn trình bày và kiểm thử trực tiếp toàn bộ luồng giao diện **Frontend** theo 3 vai trò (`VIEWER`, `DEV`, `ADMIN`), kèm dữ liệu dự phòng khi mạng hoặc Backend/LLM gặp sự cố.

---

## 1. Chuẩn bị trước khi Demo

- **Frontend:** `http://localhost:5173`
- **Backend (profile `dev`):** `http://localhost:8080`
- **Mock Server 2.1:** `http://localhost:3000`
- **Tài khoản mẫu (đã seed sẵn ở profile `dev` và có nút `Điền nhanh` ở `/login` khi bật Mock Auth):**

| Vai trò | Tên đăng nhập | Email | Mật khẩu |
| --- | --- | --- | --- |
| **VIEWER** | `dev_viewer` | `dev_viewer@local.test` | `Viewer@123` |
| **DEV** | `dev_user` | `dev_user@local.test` | `Dev@123` |
| **ADMIN** | `dev_admin` | `dev_admin@local.test` | `Admin@123` |

---

## 2. Kịch bản Demo từng bước theo Vai trò

### Phần A — Vai trò `VIEWER` (Chỉ xem Kho & Đọc tài liệu)

1. **Đăng nhập `VIEWER`:**
   - Vào `http://localhost:5173/login`, nhập `dev_viewer` / `Viewer@123` → bấm **Đăng nhập**.
   - **Màn hình phải hiển thị:**
     - Thanh điều hướng trên cùng chỉ hiển thị duy nhất mục **Kho** (ẩn hoàn toàn **Phân tích dự án mới**, **Chat**, **Cảnh báo**, **Quản trị người dùng** và linh vật Bear AI).
     - Trên trang **Kho** (`/library`), ẩn nút **+ Phân tích dự án mới** và ẩn nút **Xóa** trên các thẻ repository.
2. **Mở đọc tài liệu & Code Viewer:**
   - Bấm vào một repository trong **Kho** (ví dụ `TodoAppCloud`) → mở `/docs/1`.
   - Bấm vào một node nguồn hoặc trích dẫn `[file_path:start-end]` trong Markdown → **Code Viewer** bên phải mở đúng file, tự động cuộn tới `start_line` và tô sáng vùng dòng tương ứng.
   - Không hiển thị nút/link chuyển sang trang kiểm tra Drift.
3. **Kiểm tra Route Guard (Chặn URL vượt quyền):**
   - Gõ trực tiếp lên thanh địa chỉ: `/analyze`, `/chat`, `/drift`, hoặc `/admin/users`.
   - **Màn hình phải hiển thị:** Khối cảnh báo **HTTP 403 · Không đủ quyền** với thông báo rõ ràng **`Bạn không có quyền sử dụng chức năng này`** và nút **Quay về Kho**.
4. **Đăng xuất:** Bấm **Đăng xuất** ở góc trên bên phải → quay về `/login`.

---

### Phần B — Vai trò `DEV` (Phân tích, Chat v2, Code Viewer & Cập nhật Drift)

1. **Đăng nhập `DEV`:**
   - Đăng nhập bằng `dev_user` / `Dev@123`.
   - **Màn hình phải hiển thị:** Menu gồm **Kho**, **Phân tích dự án mới**, **Chat**, **Cảnh báo** (vẫn ẩn **Quản trị người dùng**); thử gõ `/admin/users` sẽ bị chặn với thông báo `"Bạn không có quyền sử dụng chức năng này"`.
2. **Phân tích dự án mới & Kiểm tra trùng lặp (`/analyze`):**
   - Bấm menu **Phân tích dự án mới** → chọn repo mẫu **TodoAppCloud** (`https://github.com/LeMinhSang2k5/TodoAppCloud`) → bấm **Phân tích**.
   - Nếu repo đã có trong Kho:
     - **Màn hình phải hiển thị:** Hộp thoại xác nhận **`Dự án đã có, bạn muốn cập nhật?`** kèm 2 nút **Hủy** và **Xác nhận cập nhật**.
     - Bấm **Xác nhận cập nhật** → thanh tiến trình *Đang phân tích mã nguồn từ bước 2.1* chạy đến khi hoàn tất và hiển thị nút **Mở tài liệu**.
3. **Trải nghiệm Chat v2 & Luồng chuyển mượt với Code Viewer (`/chat`):**
   - Chuyển sang tab **Chat** (`/chat`), chọn dự án cần hỏi.
   - **Trường hợp 1 — Trạng thái chờ gọi công cụ & Câu trả lời có trích dẫn:**
     - Gửi câu hỏi: *"Luồng đăng nhập và cấp JWT được xử lý ở đâu?"*
     - **Màn hình phải hiển thị:** Bong bóng chờ có hiệu ứng chấm động + nội dung **`AI đang gọi công cụ phân tích, quá trình này có thể mất vài giây...`** kèm bộ đếm giây. Khi trả về kết quả, các citation `[file_path:start-end]` hiển thị dạng nút bấm cả trong nội dung và ở danh sách `Trích dẫn:`.
   - **Trường hợp 2 — Bấm citation mở Code Viewer:**
     - Bấm vào thẻ `[server/routes/auth.js:9-28]` (hoặc citation tương ứng) → khung **Code Viewer** bên phải mở đúng file, cuộn tới đúng `start_line` và tô sáng đoạn code.
   - **Trường hợp 3 — Giữ nguyên vị trí cuộn & hội thoại khi chuyển trang / Back:**
     - Cuộn khung tin nhắn lên trên (hoặc giữ nguyên vị trí giữa cuộc trò chuyện), bấm sang tab **Kho** hoặc **Tài liệu** (`/docs/1`), sau đó bấm nút **Back** của trình duyệt (hoặc nút **← Quay lại** trên header Chat).
     - **Màn hình phải hiển thị:** Toàn bộ lịch sử hội thoại, câu đang gõ dở (nếu có) và đúng **vị trí cuộn** trước đó được khôi phục nguyên vẹn, không bị reload mất dữ liệu hay nhảy tuột xuống cuối trang.
   - **Trường hợp 4 — `found: false`:**
     - Gửi câu hỏi ngoài phạm vi mã nguồn: *"Thanh toán VNPay được xử lý ở file nào?"*
     - **Màn hình phải hiển thị:** Bong bóng gọn gàng kèm icon tìm kiếm và thông báo **`Không tìm thấy chức năng này trong mã nguồn dự án`**.
   - **Trường hợp 5 — Lỗi / Timeout & Nút Thử lại:**
     - Nếu API chat lỗi hoặc quá thời gian chờ (`60s`), banner đỏ hiển thị thông báo lỗi cụ thể kèm nút **Thử lại** để gửi lại đúng câu hỏi vừa thất bại mà không lặp tin nhắn user.
4. **Cảnh báo tài liệu cũ (`/drift`):**
   - Chuyển sang tab **Cảnh báo** (`/drift`), chọn dự án và bộ lọc `Chưa cập nhật (OPEN)`.
   - Nếu DB chưa có cảnh báo mẫu, bấm **Xem dữ liệu cảnh báo mẫu** để nạp dữ liệu kiểm thử.
   - Bấm nút **Cập nhật** trên một cảnh báo:
     - **Màn hình phải hiển thị lần lượt:**
       1. Nút chuyển sang **`Đang cập nhật...`** kèm spinner và bị vô hiệu hóa (không bấm lặp được).
       2. Khi backend trả kết quả thành công: hiện banner xanh thông báo cập nhật thành công, thẻ hiển thị **`Hoàn tất · Đã cập nhật`**, rồi tự động đóng/ẩn khỏi danh sách `OPEN`.
       3. Nếu backend báo lỗi (ví dụ `403`/`409`/`500`): giữ lại thẻ cảnh báo, hiển thị lỗi chi tiết và nút **Thử lại cập nhật**.

---

### Phần C — Vai trò `ADMIN` (Toàn quyền + Xóa repo + Quản trị người dùng)

1. **Đăng nhập `ADMIN`:**
   - Đăng nhập bằng `dev_admin` / `Admin@123`.
   - **Màn hình phải hiển thị:** Đầy đủ 5 mục điều hướng gồm **Kho**, **Phân tích dự án mới**, **Chat**, **Cảnh báo**, và **Quản trị người dùng**.
2. **Quản trị người dùng (`/admin/users`):**
   - Vào **Quản trị người dùng** → thấy danh sách các tài khoản (`dev_viewer`, `dev_user`, `dev_admin`, ...).
   - Thử đổi vai trò một tài khoản khác từ `VIEWER` sang `DEV` → hiển thị thông báo đổi vai trò thành công.
   - Thử bấm **Khóa tài khoản** → trạng thái chuyển sang `Đã khóa`, nút đổi thành **Mở khóa**.
3. **Xóa repository trong Kho (`/library`):**
   - Quay về **Kho**, bấm nút **Xóa** màu đỏ trên một repository không dùng nữa.
   - **Màn hình phải hiển thị:** Popup xác nhận xóa kèm 2 nút **Hủy** và **Xác nhận xóa**.
   - Bấm **Xác nhận xóa** → nút hiển thị `Đang xóa...` → repo biến mất khỏi danh sách ngay lập tức và hiện thông báo xóa thành công (nếu xóa hết danh sách, hiển thị màn hình Kho trống).

---

## 3. Dữ liệu Dự phòng (Dùng khi Mạng / API / LLM gặp sự cố khi thuyết trình)

### A. Kích hoạt nhanh chế độ dự phòng trên Frontend
- **Tài liệu mẫu đầy đủ (~26 tài liệu + Mermaid tương tác + Code Viewer):** Mở thẳng URL `http://localhost:5173/docs?demo=large`.
- **Cảnh báo Drift mẫu:** Trên `/drift`, bấm nút **Xem dữ liệu cảnh báo mẫu** nếu Backend chưa có alert `OPEN`.
- **Mock Auth:** Khi Backend tắt hoặc trả 404 tại `/api/auth/login`, form `/login` trong môi trường dev tự động fallback sang 3 tài khoản mẫu (`dev_viewer`, `dev_user`, `dev_admin`). Có thể ép bật bằng `VITE_MOCK_AUTH=true`.

### B. Bộ câu hỏi mẫu cho Chat
- **Câu hỏi có trích dẫn (Found = true):**
  1. `"Luồng đăng nhập hoạt động như thế nào?"`
  2. `"API lấy hồ sơ người dùng nằm ở đâu?"`
  3. `"Token JWT được ký và xác thực bằng hàm nào?"`
- **Câu hỏi ngoài phạm vi (`found: false`):**
  1. `"Thanh toán VNPay được xử lý ở file nào?"`
  2. `"Chức năng gửi email OTP bằng SendGrid viết ở đâu?"`

### C. Dữ liệu JSON mẫu dự phòng (dán vào Mock / DevTools / Postman nếu cần)

**1. Phản hồi Chat v2 hợp lệ (`found: true`):**
```json
{
  "found": true,
  "answer": "Yêu cầu đăng nhập được xử lý tại `loginHandler` [server/routes/auth.js:9-28], kiểm tra mật khẩu qua `verifyPassword` [server/services/authService.js:15-32] và ký token bằng `signAccessToken` [server/utils/jwt.js:5-18].",
  "citations": [
    { "file_path": "server/routes/auth.js", "start_line": 9, "end_line": 28 },
    { "file_path": "server/services/authService.js", "start_line": 15, "end_line": 32 },
    { "file_path": "server/utils/jwt.js", "start_line": 5, "end_line": 18 }
  ],
  "warning": null,
  "toolCallsCount": 2,
  "promptVersion": "v2",
  "model": "gemini-3.5-flash-lite"
}
```

**2. Phản hồi Chat v2 có cảnh báo trích dẫn chưa xác minh:**
```json
{
  "found": true,
  "answer": "Hàm xử lý chính nằm ở `loginHandler` [server/routes/auth.js:9-28], cần đối chiếu lại đoạn cấu hình phiên [server/config/session.js:10-25].",
  "citations": [
    { "file_path": "server/routes/auth.js", "start_line": 9, "end_line": 28 },
    { "file_path": "server/config/session.js", "start_line": 10, "end_line": 25, "verified": false, "reason": "Không tìm thấy file trong commit hiện tại" }
  ],
  "warning": "Cảnh báo: trích dẫn chưa xác minh",
  "unverifiedCitationsRemoved": 1,
  "toolCallsCount": 3
}
```

**3. Phản hồi Chat v2 không tìm thấy (`found: false`):**
```json
{
  "found": false,
  "answer": "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations": [],
  "toolCallsCount": 2
}
```

**4. Danh sách Cảnh báo tài liệu cũ mẫu (`GET /api/projects/1/drift-alerts?status=OPEN`):**
```json
{
  "projectId": 1,
  "count": 2,
  "alerts": [
    {
      "id": 101,
      "projectId": 1,
      "alertCode": "DRIFT_AUTH_LOGIN",
      "severity": "MAJOR_DRIFT",
      "status": "OPEN",
      "docId": "doc_auth_login",
      "docPath": "modules/server/routes/auth.md",
      "nodeId": "fn_server_routes_auth_post_login",
      "filePath": "server/routes/auth.js",
      "baseCommitSha": "e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd",
      "headCommitSha": "7f3a91c4d2e1b8a90123456789abcdef12345678",
      "title": "Tài liệu xác thực đăng nhập (POST /login)",
      "reason": "Hàm loginHandler trong server/routes/auth.js đã thay đổi tham số và bổ sung kiểm tra trạng thái khóa tài khoản."
    },
    {
      "id": 102,
      "projectId": 1,
      "alertCode": "DRIFT_JWT_SIGN",
      "severity": "MINOR_DRIFT",
      "status": "OPEN",
      "docId": "doc_jwt_utils",
      "docPath": "modules/server/utils/jwt.md",
      "nodeId": "fn_server_utils_jwt_sign",
      "filePath": "server/utils/jwt.js",
      "baseCommitSha": "e5588cb3a91c4d7f8820a1b2c3d4e5f67890abcd",
      "headCommitSha": "7f3a91c4d2e1b8a90123456789abcdef12345678",
      "title": "Tài liệu tạo và xác thực JWT",
      "reason": "Thời hạn token mặc định và claim role đã được cập nhật trong server/utils/jwt.js."
    }
  ]
}
```
