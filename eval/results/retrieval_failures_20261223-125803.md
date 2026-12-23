# Báo cáo lỗi truy xuất bàn giao cho Chat (Vân)

- **Thời điểm:** `2026-12-23 12:58:03`
- **Cấu hình mặc định hiện tại:** 1. Gốc (mốc ban đầu)
- **Lưu ý quan trọng:** Toàn bộ các câu liệt kê dưới đây là **lỗi do truy xuất, không phải do prompt Chat**.
- **Ghi chú dữ liệu:** 18/18 câu trong `eval/questions.json` đang tham chiếu `doc_id` cũ không còn tồn tại trong snapshot `granularity = node`.

## Danh sách câu truy xuất trượt (18 câu)

| Câu | Loại | Câu hỏi | `expected_doc_ids` | Nhóm nguyên nhân gợi ý | Ghi chú |
| --- | --- | --- | --- | --- | --- |
| `q01` | `single_file` | Endpoint đăng nhập của hệ thống là gì? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q02` | `single_file` | Hệ thống sử dụng cơ chế xác thực loại nào cho API? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q03` | `single_file` | API POST /api/auth/login nằm ở tài liệu nào? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q04` | `single_file` | Endpoint lấy thông tin hồ sơ người dùng hiện tại là gì? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q05` | `single_file` | Giới hạn tần suất gọi API hồ sơ người dùng (rate limit) là bao nhiêu? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q06` | `single_file` | Authentication dùng JWT Bearer hay session cookie? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q07` | `single_file` | Route GET /api/users/me trả về thông tin gì? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q08` | `single_file` | API /api/users/me cho phép tối đa bao nhiêu request mỗi phút? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q09` | `single_file` | Phương thức HTTP của endpoint /api/auth/login là POST hay GET? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q10` | `single_file` | Tài liệu xác thực người dùng định nghĩa auth_type nào? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q11` | `multi_file` | Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q12` | `multi_file` | Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập nào? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q13` | `multi_file` | API GET /api/users/me có bị giới hạn số request mỗi phút không? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q14` | `multi_file` | Để gọi /api/users/me cần loại token xác thực gì từ hệ thống auth? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q15` | `multi_file` | Hệ thống có những endpoint nào cho auth login và user profile? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q16` | `multi_file` | Bearer token cấp ở /api/auth/login dùng để xác thực cho API hồ sơ nào? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q17` | `multi_file` | Khi người dùng đã có JWT Bearer từ login thì rate_limit của /api/users/me là bao nhiêu? | doc-user-02 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
| `q18` | `multi_file` | Cơ chế auth_type của API đăng nhập trước khi truy cập GET /api/users/me là gì? | doc-auth-01 | DOC_NOT_INDEXED | lỗi do truy xuất, không phải do prompt Chat |
