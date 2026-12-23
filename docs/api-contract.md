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
- `GET /api/projects` → Danh sách các dự án đã lưu trong MySQL.
- `POST /api/projects/analyze`
  - **Request:** `{ "repo_url": "https://github.com/...", "branch": "main" }`
  - **Luồng xử lý:** Gọi `Group21Client` (polling) → nạp MySQL (`IngestionService`) → đồng bộ mã nguồn vào `source_files` (`CodeSourceService`, có fallback `mock-2.1/sample-repo` khi chạy dữ liệu mẫu) → lập chỉ mục Qdrant (`IndexingService`).
  - **Response (`200 OK`):** `{ "project_id", "job_id", "status", "commit_sha", "code_map", "documents" }`.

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
