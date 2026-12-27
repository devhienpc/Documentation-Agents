# Báo cáo đánh giá chất lượng tìm kiếm tài liệu (Search Evaluation)

> **Nguồn bộ câu hỏi:** CÂU MẪU (giữ nguyên bộ 25 câu mẫu từ eval/questions.json do chưa có bộ câu hỏi thật cho dự án mới) | **Số tài liệu trong chỉ mục:** 189 tài liệu (731 chunks)

## 1. Thông tin lần chạy

- **Ngày chạy:** `2026-12-28 00:30:29`
- **Mô hình embedding:** `gemini (gemini-embedding-001)`
- **Vector DB:** `Qdrant (collection: docs_chunks_t1_01_acceptance_20261228)`
- **Nguồn dữ liệu (`search.source`):** `json`
- **Project ID / Commit SHA:** `projectId=1`, `commit_sha=58629bb3d8713716511c1c59263c3f8c86816474`
- **Số tài liệu / Tổng số chunk:** 189 tài liệu / 731 chunks
- **Ngưỡng tách chunk (`search.chunk.max-chars`):** 1200 ký tự
- **Top-k đánh giá (`k`):** 5

## 2. Bảng chỉ số chất lượng (Tổng & Theo loại câu)

| Nhóm câu hỏi | Số câu | Hit@1 | Hit@3 | Hit@5 | MRR | Full Coverage@5 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| **Tổng (tất cả câu tính điểm)** | 18 | 66.67% (12/18) | 83.33% (15/18) | 94.44% (17/18) | 0.7472 | 12.50% (1) |
| `single_file` | 10 | 70.00% (7/10) | 100.00% (10/10) | 100.00% (10/10) | 0.8000 | N/A |
| `multi_file` | 8 | 62.50% (5/8) | 62.50% (5/8) | 87.50% (7/8) | 0.6813 | 12.50% (1) |

## 3. Phân tích điểm số & Câu bẫy (Trap Questions)

### 3.1 Phân bố `top_score` (Nhỏ nhất / Trung vị / Lớn nhất)

| Nhóm câu hỏi | Số câu | Min `top_score` | Median `top_score` | Max `top_score` |
| --- | ---: | ---: | ---: | ---: |
| Câu thường (có đáp án) | 18 | 0.6679 | 0.7387 | 0.8485 |
| Câu bẫy (`trap`) | 7 | 0.5898 | 0.6162 | 0.6353 |

- **Đánh giá ngưỡng tách nhóm:** Ngưỡng gợi ý top_score >= 0.6516 phân loại đúng 25/25 câu (hai nhóm tách hoàn toàn). Lưu ý: đây chỉ là gợi ý sơ bộ từ dữ liệu nhỏ, chưa phải kết luận cuối cùng.

### 3.2 Chi tiết kết quả trên các câu bẫy (không tính trúng/trượt)

| ID | Câu hỏi bẫy | `top_score` | `doc_id` đứng đầu | Tiêu đề tài liệu đứng đầu |
| --- | --- | ---: | --- | --- |
| q19 | Cổng thanh toán VNPay và Stripe được cấu hình ở file nào? | 0.6164 | `doc_fn_src_components_modals_settings_modal_panel_general` | PanelGeneral |
| q20 | Hệ thống xử lý WebSocket realtime notification như thế nào? | 0.6162 | `doc_fn_src_components_modals_settings_modal_panel_notifications` | PanelNotifications |
| q21 | Schema GraphQL cho bảng hóa đơn nằm ở đâu? | 0.6067 | `doc_fn_src_components_views_board_view_board_view` | Giao diện bảng công việc |
| q22 | Luồng gửi email OTP xác nhận quên mật khẩu dùng SMTP server nào? | 0.6335 | `doc_fn_server_routes_auth_post_api_auth_login` | Xử lý đăng nhập tài khoản |
| q23 | Cấu hình đăng nhập OAuth2 bằng Google và GitHub ở đâu? | 0.6353 | `doc_fn_src_api_client_save_auth` | saveAuth |
| q24 | Hệ thống lưu trữ file upload lên Amazon S3 bucket nào? | 0.6017 | `doc_fn_src_hooks_use_settings_use_settings_export_backup` | Xuất tệp sao lưu cấu hình hệ thống |
| q25 | Cronjob đồng bộ dữ liệu sang Elasticsearch chạy lúc mấy giờ? | 0.5898 | `doc_fn_src_components_views_upcoming_view_start_of_week` | Tính ngày đầu tuần cho UpcomingView |

## 4. So sánh với lần đo trước

_Chưa có báo cáo lần đo trước trong thư mục `eval/results/`._

## 5. Phân tích câu trượt (`Hit@5 == false`)

### 5.1 Bảng tổng hợp câu trượt và nguyên nhân

| ID | Loại | Câu hỏi | `expected_doc_ids` | Gợi ý nguyên nhân tự động | Nguyên nhân thật (người đọc điền) |
| --- | --- | --- | --- | --- | --- |
| q11 | `multi_file` | Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile và frontend tải thông tin đó ở đâu? | `[doc_fn_server_routes_settings_get_api_settings, doc_fn_src_hooks_use_settings_use_settings_reload]` | _(chưa khớp mẫu tự động)_ |  |

### 5.2 Chi tiết Top-5 trả về cho từng câu trượt

#### q11 (`multi_file`): Sau khi login thành công lấy JWT Bearer token thì gọi endpoint nào để xem profile và frontend tải thông tin đó ở đâu?
- **Tài liệu mong đợi:** `[doc_fn_server_routes_settings_get_api_settings, doc_fn_src_hooks_use_settings_use_settings_reload]` | **`spec_key` chứa:** `[Mục đích, Luồng xử lý]`
- **Gợi ý nguyên nhân tự động:** _(chưa xác định tự động)_
- **Nguyên nhân thật (người đọc tự điền):** `........................................`

| Hạng | `chunk_id` | `doc_id` | `spec_key` | Điểm | 150 ký tự đầu của văn bản |
| ---: | --- | --- | --- | ---: | --- |
| 1 | `doc_fn_src_api_client_load_saved_auth#2#0` | `doc_fn_src_api_client_load_saved_auth` | `Luồng xử lý & Gọi hàm` | 0.6849 | loadSavedAuth \| src/api/client.js \| loadSavedAuth Luồng xử lý & Gọi hàm: Lấy `token` và `raw` user từ `localStorage`. Kiểm tra sự tồn tại của cả hai. ... |
| 2 | `doc_fn_src_app_app_handle_authenticated#1#0` | `doc_fn_src_app_app_handle_authenticated` | `Tham số & Giá trị trả về` | 0.6814 | App.handleAuthenticated \| src/App.jsx \| App.handleAuthenticated Tham số & Giá trị trả về: Nhận vào `authData` (object chứa thông tin người dùng và tok... |
| 3 | `doc_fn_server_middleware_auth_require_auth#2#0` | `doc_fn_server_middleware_auth_require_auth` | `Luồng xử lý & Gọi hàm` | 0.6799 | Middleware xác thực yêu cầu \| server/middleware/auth.js \| requireAuth Luồng xử lý & Gọi hàm: Đọc header `authorization`, kiểm tra tiền tố `Bearer `. C... |
| 4 | `doc_fn_src_api_client_get_token#0#0` | `doc_fn_src_api_client_get_token` | `Mục đích` | 0.6789 | getToken \| src/api/client.js \| getToken Mục đích: Truy xuất token để đính kèm vào các yêu cầu HTTP API. |
| 5 | `doc_fn_src_api_client_get_token#1#0` | `doc_fn_src_api_client_get_token` | `Tham số & Giá trị trả về` | 0.6782 | getToken \| src/api/client.js \| getToken Tham số & Giá trị trả về: Không có tham số -&gt; string \| null |

### 5.3 Thống kê số câu trượt theo nhóm nguyên nhân tự động

| Nhóm nguyên nhân gợi ý | Số câu trượt |
| --- | ---: |
| `DOC_NOT_INDEXED` | 0 |
| `IDENTIFIER_IN_QUERY` | 0 |
| `CHUNK_TOO_LONG` | 0 |
| `MULTI_DOC_PARTIAL` | 0 |
| `LANGUAGE_MISMATCH` | 0 |
| `LABEL_SUSPECT` | 0 |

## 6. Đề xuất

- Bộ câu hỏi hiện tại vẫn đang chứa các câu mẫu (tham chiếu doc-auth-01, doc-user-02). Nhóm nên biên soạn bộ 25 câu hỏi thật bám sát các module của dự án chính trong MySQL để phản ánh sát hơn chất lượng truy xuất.
- Dù hiện có 0 câu trượt gắn nhãn IDENTIFIER_IN_QUERY, với các truy vấn nêu đích danh tên hàm hoặc tên file (như login, auth.js), tầng Chat vẫn nên kết hợp gọi SearchFacade.findNodes / findNodesByFile bên cạnh searchDocs.

## Nghiệm thu chuyển chiều trên Qdrant thật

Ngày 28/12/2026, thử nghiệm trên collection riêng `docs_chunks_t1_01_acceptance_20261228`. Dùng snapshot TodoAppCloud tại commit đã ghi ở trên, cùng bộ câu hỏi và các cờ T1-01. Ngưỡng chia đoạn của lần nghiệm thu là 1.200 ký tự. Collection chính `docs_chunks` không tham gia phép thử.

| Bước | Kết quả |
| --- | --- |
| Chuẩn bị với fake | Qdrant 128 chiều, Cosine, 731 points. Hit@5 10/18 với cùng cấu hình chia đoạn. |
| Chuyển sang Gemini | Qdrant tạo lại collection ở 768 chiều. Nạp 352 points mới, sau đó Gemini báo hết quota ngày. |
| Chạy tiếp trên cùng collection | EvalRunner dùng lại 352 chunks đã nạp và nhúng thêm 379 chunks. Không ghi nhận HTTP 400 do lệch vector trong hai lượt chạy Gemini. |
| Kiểm tra cuối bằng API Qdrant | 768 chiều, Cosine, **731 points**, gồm **5 points** có `doc_id=doc_overview`. |
| Kết quả Gemini | **Hit@5 94,44% (17/18)**, vượt mục tiêu 75%. |

Lần thử trước ở ngưỡng 3.000 ký tự đạt 94,44% với 596 points. Kết quả đầy đủ của lần đó nằm ở [báo cáo ngày 27/12](search_eval_20261227-234151.md).

## Tái hiện phép đo

Từ thư mục `backend`, chạy `mvnw.cmd "-Dspring-boot.run.profiles=eval" spring-boot:run`. Profile `eval` cung cấp nguồn JSON, snapshot TodoAppCloud, ngưỡng 1.200 ký tự, bộ câu hỏi và collection nghiệm thu. Key Gemini lấy từ `.env`. Nếu phép đo bị dừng vì quota, chạy lại lệnh trên để dùng lại các points vừa nạp. Khi cần kiểm tra chuyển chiều lại từ đầu, chọn một collection thử nghiệm mới và lần lượt chạy `fake` 128 chiều và Gemini 768 chiều trên collection đó.
