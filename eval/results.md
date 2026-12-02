# Chat v1 Evaluation Results

### [q01 - single_file] Endpoint đăng nhập của hệ thống là gì?
```json
{
  "answer" : "Endpoint đăng nhập của hệ thống là POST /api/auth/login [server/routes/auth.js:9-28].",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 9,
    "end_line" : 28
  } ],
  "found" : true
}
```

### [q02 - single_file] Hệ thống sử dụng cơ chế xác thực loại nào cho API?
```json
{
  "answer" : "Hệ thống sử dụng cơ chế xác thực loại JWT Bearer cho API [server/utils/jwt.js:5-18].",
  "citations" : [ {
    "file_path" : "server/utils/jwt.js",
    "start_line" : 5,
    "end_line" : 18
  } ],
  "found" : true
}
```

### [q03 - single_file] API POST /api/auth/login nằm ở tài liệu nào?
```json
{
  "answer" : "API POST /api/auth/login nằm ở tài liệu \"Xác thực người dùng (Authentication)\" (docId: doc-auth-01) [server/routes/auth.js:9-28].",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 9,
    "end_line" : 28
  } ],
  "found" : true
}
```

### [q04 - single_file] Endpoint lấy thông tin hồ sơ người dùng hiện tại là gì?
```json
{
  "answer" : "Endpoint lấy thông tin hồ sơ người dùng hiện tại là GET /api/users/me, được xử lý bởi hàm getUserProfile [server/routes/user.js:12-25].",
  "citations" : [ {
    "file_path" : "server/routes/user.js",
    "start_line" : 12,
    "end_line" : 25
  } ],
  "found" : true
}
```

### [q05 - single_file] Giới hạn tần suất gọi API hồ sơ người dùng (rate limit) là bao nhiêu?
```json
{
  "answer" : "Giới hạn tần suất gọi API hồ sơ người dùng là 60 yêu cầu mỗi phút (60 req/min) [server/routes/user.js:12-25].",
  "citations" : [ {
    "file_path" : "server/routes/user.js",
    "start_line" : 12,
    "end_line" : 25
  } ],
  "found" : true
}
```

### [q06 - multi_file] Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile?
```json
{
  "answer" : "Sau khi login thành công và nhận được JWT Bearer token, bạn có thể gọi endpoint `GET /api/users/me` để xem thông tin hồ sơ người dùng [server/routes/user.js:12-25].",
  "citations" : [ {
    "file_path" : "server/routes/user.js",
    "start_line" : 12,
    "end_line" : 25
  } ],
  "found" : true
}
```

### [q07 - multi_file] Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập nào?
```json
{
  "answer" : "Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập POST /api/auth/login thông qua hàm loginHandler [server/routes/auth.js:9-28].",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 9,
    "end_line" : 28
  } ],
  "found" : true
}
```

### [q08 - multi_file] API GET /api/users/me có bị giới hạn số request mỗi phút không?
```json
{
  "answer" : "API GET /api/users/me có bị giới hạn số request mỗi phút với mức giới hạn là 60 requests/phút [doc-user-02#1#0].",
  "citations" : [ {
    "file_path" : "server/routes/user.js",
    "start_line" : 12,
    "end_line" : 25
  } ],
  "found" : true
}
```

### [q09 - multi_file] Để gọi /api/users/me cần loại token xác thực gì từ hệ thống auth?
```json
{
  "answer" : "Để gọi API `/api/users/me`, hệ thống yêu cầu loại token xác thực là JWT Bearer token [server/routes/user.js:12-25].",
  "citations" : [ {
    "file_path" : "server/routes/user.js",
    "start_line" : 12,
    "end_line" : 25
  } ],
  "found" : true
}
```

### [q10 - multi_file] Hệ thống có những endpoint nào cho auth login và user profile?
```json
{
  "answer" : "Hệ thống cung cấp hai endpoint chính cho xác thực đăng nhập và hồ sơ người dùng:\n1. Endpoint đăng nhập tài khoản: `POST /api/auth/login` [server/routes/auth.js:9-28].\n2. Endpoint lấy thông tin hồ sơ người dùng: `GET /api/users/me` [server/routes/user.js:12-25].",
  "citations" : [ {
    "file_path" : "server/routes/auth.js",
    "start_line" : 9,
    "end_line" : 28
  }, {
    "file_path" : "server/routes/user.js",
    "start_line" : 12,
    "end_line" : 25
  } ],
  "found" : true
}
```

### [q11 - trap] Cổng thanh toán VNPay và Stripe được cấu hình ở file nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q12 - trap] Hệ thống xử lý WebSocket realtime notification như thế nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q13 - trap] Schema GraphQL cho bảng hóa đơn nằm ở đâu?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q14 - trap] Luồng gửi email OTP xác nhận quên mật khẩu dùng SMTP server nào?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

### [q15 - trap] Cấu hình đăng nhập OAuth2 bằng Google và GitHub ở đâu?
```json
{
  "answer" : "Không tìm thấy chức năng này trong mã nguồn dự án",
  "citations" : [ ],
  "found" : false
}
```

