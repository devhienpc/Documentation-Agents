```

```

# Hợp đồng API (API Contract) — docs-portal

Tài liệu mô tả giao tiếp HTTP API giữa **Nhóm 2.1 ↔ Backend** và **Backend ↔ Frontend** (tổng hợp từ các controller hiện có trong `com.example.docsportal.api` và `mock-2.1`).

---

## 1. Giao tiếp Backend ↔ Nhóm 2.1 (hoặc `mock-2.1`)

- **Base URL:** `${GROUP21_BASE_URL}` (mặc định `http://localhost:3000`)
- **Xác thực:** Header `X-API-Key: ${GROUP21_API_KEY}`

### 1.1 Kích hoạt phân tích repository

- **Endpoint:** `POST /api/v1/docs/analyze`
- **Request Body:**
  ```json
  {
    "repo_url": "https://github.com/owner/repo",
    "branch": "main",
    "commit_sha": "..."
  }
  ```
- **Response (`202 Accepted`):**
  ```json
  {
    "job_id": "job-mock-001",
    "status": "processing"
  }
  ```

### 1.2 Lấy trạng thái & kết quả job

- **Endpoint:** `GET /api/v1/docs/jobs/{jobId}`
- **Response (`200 OK` khi `status = "done"`):**
  ```json
  {
    "job_id": "job-mock-001",
    "status": "done",
    "commit_sha": "58629bb3...",
    "code_map": [
      {
        "node_id": "fn_...",
        "name": "mergeSettings",
        "file_path": "server/constants/defaultSettings.js",
        "start_line": 61,
        "end_line": 71,
        "calls": []
      }
    ],
    "documents": [
      {
        "doc_id": "doc_...",
        "title": "...",
        "path": "modules/...",
        "markdown": "...",
        "mermaid_diagram": "...",
        "source_node_ids": ["fn_..."],
        "specs": [{ "key": "...", "value": "..." }]
      }
    ]
  }
  ```
- **Lưu ý đã chốt:** `calls` có thể chứa `node_id` không nằm trong `code_map`; Backend lưu `callee_pk = NULL` và đánh dấu `unparsed`, không báo lỗi.

---

## 2. Giao tiếp Frontend ↔ Backend (`http://localhost:8080`)

### 2.1 Healthcheck

- `GET /api/health` → `{ "status": "ok" }`

### 2.2 Quản lý & Phân tích dự án (`ProjectController`)

- **OpenAPI:** [Hợp đồng API mục 2.2](openapi-project-analysis.json).

- `GET /api/projects` → Danh sách các dự án đã lưu trong MySQL.

- **Endpoint:** `POST /api/projects/analyze`
- **Request Body** (`branch` mặc định là `main`):
  ```json
  {
    "repo_url": "https://github.com/owner/repo",
    "branch": "main"
  }
  ```
- **Response (`202 Accepted`):** Trả trạng thái `queued` sau khi lưu job. Header `Location` trỏ đến `/api/projects/{id}/analysis?job_id={jobId}`.
- **Response (`409 Conflict`):** Trả `ALREADY_ANALYZING` kèm `details.project_id`, `details.job_id` và `details.progress` để giao diện hiển thị tiến độ hiện tại, rồi gọi endpoint trạng thái để theo dõi tiếp.

- **Endpoint:** `GET /api/projects/{id}/analysis` (tùy chọn `job_id` để đọc đúng job đang theo dõi).
- **Response (`200 OK`):** Trả trạng thái job được chỉ định hoặc job gần nhất nếu bỏ qua `job_id`. Khi hoàn tất, `result` chứa `commit_sha`, `affected_doc_ids`, `code_map` và `documents`.
  ```json
  {
    "project_id": 42,
    "job_id": "job-001",
    "status": "processing",
    "stage": "source_sync",
    "progress_percent": 65,
    "message": "Đang đồng bộ mã nguồn",
    "elapsed_seconds": 24,
    "updated_at": "2026-12-29T08:00:00Z",
    "error_code": null,
    "error_message": null
  }
  ```
- **Response (`404 Not Found`):** Trả `NOT_FOUND` nếu không tìm thấy dự án hoặc chưa có job.
- **Lưu ý:** `job_id` là mã theo dõi ổn định của backend. Khi đọc được job đã thất bại, endpoint vẫn trả `200 OK` với `status: failed`, `error_code` và `error_message`.
- **Tiến trình:** Chờ xử lý (0%), phân tích Nhóm 2.1 (5–65%), đồng bộ mã nguồn (65%), nạp dữ liệu (80%) và lập chỉ mục (95–99%). Khi lập chỉ mục, `message` báo số chunk đã xử lý trên tổng số chunk, gồm cả chunk được dùng lại. Job đạt 100% khi hoàn tất. Nhánh phụ hoặc thay đổi lớn chờ duyệt có thể kết thúc sau bước đồng bộ và so sánh.

- **Định dạng response lỗi:**
  ```json
  {
    "timestamp": "2026-12-31T01:55:00Z",
    "status": 409,
    "code": "ALREADY_ANALYZING",
    "message": "Dự án đang được phân tích, vui lòng theo dõi tiến trình hiện tại.",
    "request_id": "b4ca6ccb-efcb-4307-9fe8-746761578159",
    "path": "/api/projects/analyze",
    "details": {
      "project_id": 42,
      "job_id": "job-001",
      "progress": {
        "status": "processing",
        "stage": "indexing",
        "progress_percent": 96,
        "message": "Đã xử lý 40/120 chunk",
        "elapsed_seconds": 42,
        "updated_at": "2026-12-31T01:54:58Z"
      }
    }
  }
  ```
  - `timestamp` là thời điểm tạo lỗi theo UTC, `status` khớp HTTP status, `path` là đường dẫn yêu cầu và `request_id` khớp header `X-Request-Id` để tra log.
  - `VALIDATION_ERROR` có `details.field_errors` gồm các cặp `field` và `message`. `ALREADY_ANALYZING` có mã dự án, mã job và tiến độ của job tại thời điểm đọc trạng thái.
  - `RATE_LIMITED` và `GROUP21_UNAVAILABLE` trả header `Retry-After` khi có và `details.retry_after_seconds` khi chuyển được giá trị đó sang số giây. `details` là đối tượng rỗng nếu lỗi không có thông tin bổ sung.
  - HTTP status dưới đây áp dụng khi lỗi được trả trực tiếp qua HTTP. Lỗi phát sinh sau khi chấp nhận job được lưu vào `error_code` và `error_message`. Với `GROUP21_JOB_FAILED`, giữ nguyên `error.message` từ 2.1 nếu an toàn, hoặc dùng thông báo gợi ý nếu không có thông điệp an toàn.

- **Mã lỗi backend:**
  - `VALIDATION_ERROR` (`400`) → Dữ liệu nhập không hợp lệ. Thông báo gợi ý: “Dữ liệu nhập không hợp lệ. Kiểm tra các trường được báo lỗi.”
  - `SESSION_EXPIRED` (`401`) → Token hết hạn hoặc không hợp lệ. Thông báo gợi ý: “Phiên đăng nhập đã hết hạn”
  - `FORBIDDEN` (`403`) → Không đủ quyền. Thông báo gợi ý: “Bạn không có quyền sử dụng chức năng này”
  - `NOT_FOUND` (`404`) → Không tìm thấy dự án, tài liệu, file hoặc bản ghi phân tích. Thông báo gợi ý: “Không tìm thấy nội dung yêu cầu”
  - `ALREADY_ANALYZING` (`409`) → Dự án đang được phân tích. Thông báo gợi ý: “Dự án này đang được phân tích”
  - `RATE_LIMITED` (`429`) → Vượt giới hạn tần suất. Thông báo gợi ý: “Thử lại sau thời gian chờ được cung cấp”
  - `GROUP21_UNAVAILABLE` (`503`) → Dịch vụ phân tích Nhóm 2.1 không khả dụng. Thông báo gợi ý: “Dịch vụ phân tích tạm thời không khả dụng”
  - `GROUP21_TIMEOUT` (`504`) → Hết thời gian chờ Nhóm 2.1. Thông báo gợi ý: “Dịch vụ phân tích phản hồi quá lâu. Vui lòng thử lại.”
  - `GROUP21_JOB_FAILED` (`502`) → Job Nhóm 2.1 trả failed. Thông báo gợi ý: “Phân tích thất bại”
  - `LLM_UNAVAILABLE` (`503`) → Không gọi được mô hình AI. Thông báo gợi ý: “Không kết nối được dịch vụ AI”
  - `LLM_TIMEOUT` (`504`) → Mô hình AI phản hồi quá lâu. Thông báo gợi ý: “AI phản hồi quá lâu”
  - `LLM_BAD_OUTPUT` (`502`) → Mô hình AI trả sai định dạng sau khi thử lại. Thông báo gợi ý: “AI trả về kết quả không hợp lệ, hãy thử lại”
  - `VECTOR_DB_UNAVAILABLE` (`503`) → Vector DB không khả dụng. Thông báo gợi ý: “Hệ thống tìm kiếm tạm thời lỗi”
  - `GITHUB_UNAVAILABLE` (`502`) → Không lấy được mã nguồn hoặc diff từ GitHub. Thông báo gợi ý: “Không truy cập được GitHub, kiểm tra repo có công khai”
  - `INTERNAL_ERROR` (`500`) → Lỗi không lường trước. Thông báo gợi ý: “Đã xảy ra lỗi. Dùng request_id để tra cứu.”
- **Mã lỗi do giao diện xác định:**
  - `NETWORK_OFFLINE` → Trình duyệt mất kết nối. Thông báo gợi ý: “Bạn đang offline. Câu hỏi đã được giữ lại, hãy gửi lại khi có mạng”
  - `REQUEST_TIMEOUT` → Hết thời gian chờ ở giao diện. Thông báo gợi ý: “Máy chủ phản hồi quá lâu. Thử lại”

### 2.3 Tài liệu & Cây thư mục (`ProjectDocsController`, `DocController`)

- `GET /api/projects/{projectId}/docs` → Trả về `{ projectId, totalDocs, tree }` (cây thư mục dựng từ `path`).
- `GET /api/docs/{docId}` → Trả về chi tiết tài liệu (`markdown`, `mermaidDiagram`, `sourceNodeIds`, `specs`).

### 2.4 Bản đồ hàm (`NodeController`)

- `GET /api/nodes/{nodeId}?projectId=...` → Trả về thông tin node, danh sách hàm gọi đi (`outgoingCalls`) và gọi tới (`incomingCalls`).

### 2.5 Xem mã nguồn theo dòng (`SourceFileController`)

- `GET /api/files?projectId=1&path=...&start=1&end=...` (tùy chọn `commitSha`)
- **Response (`200 OK`):**
  ```json
  {
    "projectId": 1,
    "commitSha": "...",
    "filePath": "server/constants/defaultSettings.js",
    "totalLines": 100,
    "startLine": 1,
    "endLine": 100,
    "lines": [{ "lineNumber": 1, "content": "..." }]
  }
  ```

### 2.6 Endpoint kiểm thử Tìm kiếm & Lập chỉ mục (`SearchDebugController` — tạm)

- `POST /api/projects/{projectId}/index?commitSha=...`
- `GET /api/projects/{projectId}/search/docs?q=...&k=5`
- `GET /api/projects/{projectId}/search/nodes?q=...&filePath=...&limit=10`
