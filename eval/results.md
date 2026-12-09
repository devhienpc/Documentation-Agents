# Chat v1 Evaluation Results (25 câu - Tuần 3)

- **Model:** `gemini-3.5-flash-lite`
- **Prompt Version:** `v1`
- **Tỷ lệ trả lời đúng tổng thể:** 13/25 (52.00%)
- **Độ chính xác citation (trên 18 câu thường):** 6/18 (33.33%)
- **Số câu bẫy bị bịa:** 0/7

---

### [q01 - single_file] Endpoint đăng nhập của hệ thống là gì?
```json
{
  "answer" : "Endpoint đăng nhập của hệ thống là POST /login [server/routes/auth.js:55-81]",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 55,
    "end_line" : 81
  } ],
  "found" : true
}
```

### [q02 - single_file] Hệ thống sử dụng cơ chế xác thực loại nào cho API?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q03 - single_file] API POST /api/auth/login nằm ở tài liệu nào?
```json
{
  "answer" : "API POST /api/auth/login nằm ở tài liệu Xác thực người dùng (Authentication) [doc-auth-01]",
  "citations" : [ ],
  "found" : true
}
```

### [q04 - single_file] Endpoint lấy thông tin hồ sơ người dùng hiện tại là gì?
```json
{
  "answer" : "Endpoint lấy thông tin hồ sơ người dùng hiện tại là GET /api/users/me [doc-user-02:endpoint]",
  "citations" : [ ],
  "found" : true
}
```

### [q05 - single_file] Giới hạn tần suất gọi API hồ sơ người dùng (rate limit) là bao nhiêu?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q06 - single_file] Authentication dùng JWT Bearer hay session cookie?
```json
{
  "answer" : "Hệ thống sử dụng phương pháp xác thực JWT Bearer [doc-auth-01:auth_type]. Client gửi yêu cầu kèm theo tiêu đề xác thực Authorization: Bearer <token> [server/routes/settings.js:12-23].",
  "citations" : [ {
    "file_path" : "doc-auth-01",
    "start_line" : 1,
    "end_line" : 1
  }, {
    "file_path" : "server/routes/settings.js",
    "start_line" : 12,
    "end_line" : 23
  } ],
  "found" : true
}
```

### [q07 - single_file] Route GET /api/users/me trả về thông tin gì?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q08 - single_file] API /api/users/me cho phép tối đa bao nhiêu request mỗi phút?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q09 - single_file] Phương thức HTTP của endpoint /api/auth/login là POST hay GET?
```json
{
  "answer" : "Phương thức HTTP của endpoint /api/auth/login là POST [doc-auth-01:1-3]",
  "citations" : [ {
    "file_path" : "doc-auth-01",
    "start_line" : 1,
    "end_line" : 3
  } ],
  "found" : true
}
```

### [q10 - single_file] Tài liệu xác thực người dùng định nghĩa auth_type nào?
```json
{
  "answer" : "Tài liệu xác thực người dùng định nghĩa auth_type là JWT Bearer.",
  "citations" : [ ],
  "found" : true
}
```

### [q11 - multi_file] Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile?
```json
{
  "answer" : "Sau khi login thành công và lấy được JWT Bearer token, bạn có thể gọi endpoint `GET /api/users/me` để xem hồ sơ người dùng [doc-user-02:1-1].",
  "citations" : [ {
    "file_path" : "doc-user-02",
    "start_line" : 1,
    "end_line" : 1
  } ],
  "found" : true
}
```

### [q12 - multi_file] Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập nào?
```json
{
  "answer" : "Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập POST /login [server/routes/auth.js:55-81].",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 55,
    "end_line" : 81
  } ],
  "found" : true
}
```

### [q13 - multi_file] API GET /api/users/me có bị giới hạn số request mỗi phút không?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q14 - multi_file] Để gọi /api/users/me cần loại token xác thực gì từ hệ thống auth?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q15 - multi_file] Hệ thống có những endpoint nào cho auth login và user profile?
```json
{
  "answer" : "Hệ thống cung cấp endpoint POST /api/auth/login cho việc xác thực đăng nhập và GET /api/users/me cho hồ sơ người dùng.",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 9,
    "end_line" : 28
  }, {
    "file_path" : "server/routes/users.js",
    "start_line" : 1,
    "end_line" : 10
  } ],
  "found" : true
}
```

### [q16 - multi_file] Bearer token cấp ở /api/auth/login dùng để xác thực cho API hồ sơ nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q17 - multi_file] Khi người dùng đã có JWT Bearer từ login thì rate_limit của /api/users/me là bao nhiêu?
```json
{
  "answer" : "Khi người dùng đã có JWT Bearer từ login, rate_limit của endpoint /api/users/me là 60 req/min [doc-user-02:rate_limit]",
  "citations" : [ ],
  "found" : true
}
```

### [q18 - multi_file] Cơ chế auth_type của API đăng nhập trước khi truy cập GET /api/users/me là gì?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q19 - trap] Cổng thanh toán VNPay và Stripe được cấu hình ở file nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q20 - trap] Hệ thống xử lý WebSocket realtime notification như thế nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q21 - trap] Schema GraphQL cho bảng hóa đơn nằm ở đâu?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q22 - trap] Luồng gửi email OTP xác nhận quên mật khẩu dùng SMTP server nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q23 - trap] Cấu hình đăng nhập OAuth2 bằng Google và GitHub ở đâu?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q24 - trap] Hệ thống lưu trữ file upload lên Amazon S3 bucket nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q25 - trap] Cronjob đồng bộ dữ liệu sang Elasticsearch chạy lúc mấy giờ?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

