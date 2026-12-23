# Kiểm tra tính hợp lệ của đáp án chuẩn (`question_validation`)

- **Nguồn dữ liệu:** eval\raw_results\raw_result_58629bb.json
- **Commit SHA:** `58629bb3d8713716511c1c59263c3f8c86816474`
- **Tổng câu hỏi:** 25 (18 câu không phải trap)
- **Số câu có đáp án không còn khớp dữ liệu thật:** **18/18**
- **Số lượt `expected_doc_ids` không tồn tại:** 18
- **Số lượt `expected_node_ids` không tồn tại trong `code_map`:** 0

> **Lưu ý:** Báo cáo này CHỈ liệt kê và gợi ý ánh xạ cho Vân duyệt, **KHÔNG** tự động sửa `eval/questions.json`.

## Danh sách câu cần rà soát

| Câu | Loại | Câu hỏi | `expected_doc_ids` thiếu | `expected_node_ids` thiếu | Gợi ý ánh xạ `node -> doc_id` |
| --- | --- | --- | --- | --- | --- |
| `q01` | `single_file` | Endpoint đăng nhập của hệ thống là gì? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q02` | `single_file` | Hệ thống sử dụng cơ chế xác thực loại nào cho API? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q03` | `single_file` | API POST /api/auth/login nằm ở tài liệu nào? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q04` | `single_file` | Endpoint lấy thông tin hồ sơ người dùng hiện tại là gì? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q05` | `single_file` | Giới hạn tần suất gọi API hồ sơ người dùng (rate limit) là bao nhiêu? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q06` | `single_file` | Authentication dùng JWT Bearer hay session cookie? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q07` | `single_file` | Route GET /api/users/me trả về thông tin gì? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q08` | `single_file` | API /api/users/me cho phép tối đa bao nhiêu request mỗi phút? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q09` | `single_file` | Phương thức HTTP của endpoint /api/auth/login là POST hay GET? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q10` | `single_file` | Tài liệu xác thực người dùng định nghĩa auth_type nào? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q11` | `multi_file` | Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q12` | `multi_file` | Luồng xác thực JWT Bearer bắt đầu từ endpoint đăng nhập nào? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q13` | `multi_file` | API GET /api/users/me có bị giới hạn số request mỗi phút không? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q14` | `multi_file` | Để gọi /api/users/me cần loại token xác thực gì từ hệ thống auth? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q15` | `multi_file` | Hệ thống có những endpoint nào cho auth login và user profile? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q16` | `multi_file` | Bearer token cấp ở /api/auth/login dùng để xác thực cho API hồ sơ nào? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q17` | `multi_file` | Khi người dùng đã có JWT Bearer từ login thì rate_limit của /api/users/me là bao nhiêu? | doc-user-02 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
| `q18` | `multi_file` | Cơ chế auth_type của API đăng nhập trước khi truy cập GET /api/users/me là gì? | doc-auth-01 | - | _(cần gán `expected_node_ids` hoặc chọn `doc_id` thủ công)_ |
