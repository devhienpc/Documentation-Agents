# Tổng quan Dự án — Docs Portal (Documentation Agents)

**Repository:** `https://github.com/devhienpc/Documentation-Agents`  
**Nhánh chính:** `main`  
**Cập nhật:** 25/12/2026

---

## 1. Giới thiệu & Mục tiêu

**Docs Portal (Documentation Agents)** là cổng web xem tài liệu kỹ thuật, tra cứu mã nguồn và hỏi đáp AI có trích dẫn cho các repository GitHub.

Hệ thống giải quyết 4 bài toán chính:
1. **Tự động sinh & quản lý tài liệu kỹ thuật:** Backend gọi dịch vụ phân tích của **Nhóm 2.1** (hoặc `mock-2.1` khi chạy local) để nhận bộ tài liệu Markdown, sơ đồ Mermaid, `specs` và bản đồ mã nguồn (`code_map`), sau đó nạp vào MySQL và lập chỉ mục vector trên Qdrant.
2. **Xem tài liệu & đối chiếu mã nguồn gốc:** Hiển thị cây thư mục tài liệu, sơ đồ Mermaid, thông tin `node` (hàm gọi đi/gọi tới) và nội dung mã nguồn theo đúng `commit_sha` và số dòng.
3. **Hỏi đáp mã nguồn (Chat Agent):** Hỗ trợ hỏi đáp nhiều bước bằng công cụ (tool calling) qua Google Gemini API, kèm kiểm chứng trích dẫn `[file_path:start_line-end_line]`.
4. **Phát hiện & xử lý lệch tài liệu (Doc-Drift):** Theo dõi commit mới (thủ công hoặc qua cron hàng ngày), so sánh thay đổi mã nguồn, phân loại mức độ lệch (`no_change`, `minor`, `major_drift`), tạo cảnh báo và hỗ trợ làm mới tài liệu bị ảnh hưởng.

---

## 2. Kiến trúc tổng thể

```mermaid
flowchart LR
    User["Người dùng (VIEWER / DEV / ADMIN)"] --> FE["Frontend (React + Vite :5173)"]
    FE -->|"REST API + JWT Bearer"| BE["Backend (Spring Boot :8080)"]
    BE -->|"POST /api/v1/docs/analyze\nGET /api/v1/docs/jobs/{id}"| G21["Dịch vụ Nhóm 2.1 / mock-2.1 (:3000)"]
    BE --> DB[("MySQL 8.0 (:3306)")]
    BE --> Qdrant[("Qdrant Vector DB (:6333)")]
    BE -->|"Chat & Drift Classification"| LLM["Google Gemini API"]
    BE -->|"Tải code & diff theo commit"| GH["GitHub"]
```

---

## 3. Công nghệ sử dụng

| Tầng | Công nghệ |
| --- | --- |
| **Backend** | Java 21, Spring Boot 3.4.1 (`spring-boot-starter-web`, `data-jpa`, `validation`, `security`), JWT (`jjwt` 0.12.6), Flyway (`flyway-core`, `flyway-mysql`), Lombok |
| **Frontend** | React 18.3, TypeScript 5.7, Vite 6, React Router 7, `react-markdown`, `mermaid` 11, `dompurify`, Vitest |
| **Database & Vector DB** | MySQL 8.0, Qdrant |
| **AI & Embedding** | Google Gemini API (`LLM_MODEL`, mặc định `gemini-3.5-flash-lite`), embedding configurable (`fake` \| `ollama` \| `openai`) |
| **Kiểm thử** | JUnit / Spring Boot Test / Spring Security Test / H2 (MySQL mode), Vitest (frontend) |
| **Giả lập & Hạ tầng** | Node.js / Express (`mock-2.1`), Docker Compose (`docker-compose.yml`) |

---

## 4. Cấu trúc thư mục

```text
Documentation-Agents/
├── backend/                  # Spring Boot 3.4.1 (Java 21, Maven Wrapper, Flyway)
│   └── src/main/
│       ├── java/com/example/docsportal/
│       │   ├── ai/           # ChatAgentService, ChatToolsService, CitationVerifier, GeminiLLMClient
│       │   ├── api/          # REST Controllers, CorsConfig, ChatAccessGuard
│       │   ├── auth/         # AdminBootstrapInitializer, DevSampleUsersInitializer, UserManagementService
│       │   ├── client/       # Group21Client & healthcheck
│       │   ├── code/         # CodeSourceService, DriftAnalysisService (sync code & diff)
│       │   ├── domain/       # Repository & entity/record dữ liệu
│       │   ├── drift/        # LlmDriftClassifier, DriftClassificationService, DriftScheduledMonitorService
│       │   ├── dto/          # Request/Response DTOs
│       │   ├── eval/         # Bộ đánh giá Doc-Drift
│       │   ├── ingestion/    # AnalysisJobService, IngestionService, DevRawResultSeedInitializer
│       │   ├── project/      # ProjectLibraryService
│       │   ├── search/       # Chunking, EmbeddingService, QdrantVectorStore, SearchFacade, Doc/Node search
│       │   └── security/     # SecurityConfig, JwtService, JwtAuthenticationFilter
│       └── resources/
│           ├── application.yml
│           ├── application-dev.yml
│           ├── application-mock.yml
│           ├── db/migration/ # Flyway migrations (V1 → V13)
│           └── seed/         # Dữ liệu seed TodoAppCloud cho profile dev
├── frontend/                 # React + Vite + TypeScript (:5173)
│   └── src/
│       ├── api/              # REST clients (client, libraryApi, chatApi, codeApi, driftApi, usersApi)
│       ├── components/       # DocTree, MarkdownView, MermaidView, CodeViewer, ChatBox, ProtectedRoute...
│       ├── context/          # AuthContext, AnalyzeContext, ChatSessionContext, CodeViewerContext
│       ├── data/             # Dữ liệu fallback mock khi BE chưa sẵn sàng
│       ├── hooks/            # useAnalyzeJob
│       ├── pages/            # Login, Register, Library, Home (Analyze), Docs, Chat, Drift, AdminUsers
│       └── utils/            # parseCitation, openCode, authStorage
├── mock-2.1/                 # Mock server giả lập API Nhóm 2.1 (:3000) + fixtures & sample-repo
├── prompts/                  # System prompt cho Chat (v1–v3) và Doc-Drift (drift_v2, drift_v3)
├── eval/                     # Bộ câu hỏi, drift cases, patches & kết quả đánh giá
├── docs/                     # Tài liệu kỹ thuật (api-contract.md, tien-do-tuan-4.md, tong-quan-du-an.md)
├── docker-compose.yml        # MySQL 8.0 & Qdrant
├── dev.ps1                   # Script khởi động nhanh trên Windows
├── DEMO_SCRIPT.md            # Kịch bản demo
└── .env.example              # Mẫu biến môi trường
```

---

## 5. Phân quyền (RBAC) & Màn hình Frontend

Hệ thống sử dụng **Spring Security + JWT** với 3 vai trò: `VIEWER`, `DEV`, `ADMIN`.

| Route FE | Trang | Quyền truy cập | Chức năng chính |
| --- | --- | --- | --- |
| `/login` | `LoginPage` | Public | Đăng nhập lấy JWT token |
| `/register` | `RegisterPage` | Public | Đăng ký tài khoản mới (mặc định `VIEWER`) |
| `/library` | `LibraryPage` | `VIEWER`, `DEV`, `ADMIN` | Danh sách repository đã phân tích, trạng thái & số tài liệu cũ; `DEV`/`ADMIN` có nút phân tích mới, `ADMIN` được xóa repo |
| `/docs`, `/docs/:projectId` | `DocsPage` | `VIEWER`, `DEV`, `ADMIN` | Xem cây tài liệu, nội dung Markdown, sơ đồ Mermaid, `specs` và mã nguồn gốc theo dòng |
| `/analyze` | `HomePage` | `DEV`, `ADMIN` | Nhập URL GitHub, chọn nhánh, kiểm tra trùng lặp và chạy phân tích repository |
| `/chat` | `ChatPage` | `DEV`, `ADMIN` | Hỏi đáp AI về mã nguồn/tài liệu kèm trích dẫn và mở nhanh `CodeViewer` |
| `/drift` | `DriftPage` | `DEV`, `ADMIN` | Xem cảnh báo Doc-Drift, chạy kiểm tra / kích hoạt cập nhật tài liệu |
| `/admin/users` | `AdminUsersPage` | `ADMIN` | Quản lý người dùng (tạo, sửa, đổi vai trò, khóa/mở, xóa) |

---

## 6. Cơ sở dữ liệu & Flyway Migrations (`V1` → `V13`)

| Version | File | Nội dung chính |
| --- | --- | --- |
| `V1` | `V1__init.sql` | Khởi tạo schema cốt lõi (`projects`, `documents`, `doc_specs`, `code_map_nodes`, `node_calls`, `chunks`, `chat_messages`...) |
| `V2` | `V2__add_source_files_and_jobs.sql` | Thêm bảng `source_files` và `analysis_jobs` |
| `V3` | `V3__dedup_and_unique_node_calls.sql` | Khử trùng lặp và thêm ràng buộc unique cho `node_calls` |
| `V4` | `V4__create_drift_alerts.sql` | Thêm bảng `drift_alerts` |
| `V5` | `V5__add_drift_snapshots.sql` | Thêm bảng `code_map_node_snapshots` và `doc_source_nodes` |
| `V6` | `V6__auth_and_project_library.sql` | Thêm bảng `users`, bổ sung `display_name`, `branch`, `last_analyzed_at`, `created_by` và unique `(repo_url, branch)` cho `projects` |
| `V7` | `V7__add_document_stale_columns.sql` | Thêm `is_stale`, `stale_reason` vào `documents` |
| `V8` | `V8__add_chat_v2_columns.sql` | Thêm `user_id`, `warning`, `prompt_version`, `model`, `tool_calls_count` vào `chat_messages` |
| `V9` | `V9__add_drift_alert_update_context.sql` | Thêm `source_owner`, `source_repo`, `source_branch`, `changed_files` vào `drift_alerts` |
| `V10` | `V10__add_document_source_commit.sql` | Thêm `source_commit_sha` vào `documents` |
| `V11` | `V11__add_error_code_and_raw_result.sql` | Thêm `error_code`, `raw_result` vào `analysis_jobs` |
| `V12` | `V12__add_drift_update_support.sql.sql` | Thêm `current_commit_sha`, `is_stale` vào `projects`; thêm `update_job_id` vào `drift_alerts` |
| `V13` | `V13__add_project_tracked_branch.sql` | Thêm `tracked_branch` vào `projects` |

---

## 7. Danh sách REST API chính (Backend `:8080`)

Chi tiết payload xem thêm tại [api-contract.md](./api-contract.md).

### Xác thực & Người dùng
- `POST /api/auth/register`, `POST /api/auth/login` *(public)*
- `GET /api/me`, `PATCH /api/me`, `DELETE /api/me`
- `GET|POST /api/users`, `GET|PUT|DELETE /api/users/{id}`, `PATCH /api/users/{id}/role`, `PATCH /api/users/{id}/status` *(chỉ `ADMIN`)*

### Kho & Phân tích dự án
- `GET /api/health`
- `GET /api/library`
- `GET /api/projects`
- `POST /api/projects/analyze` *(`DEV`, `ADMIN`)*
- `DELETE /api/projects/{id}` *(chỉ `ADMIN`)*

### Tài liệu, Bản đồ hàm & Mã nguồn
- `GET /api/projects/{id}/docs`
- `GET /api/docs`, `GET /api/docs/{docId}`
- `GET /api/nodes/{nodeId}?projectId=...`
- `GET /api/files?projectId=...&path=...&start=...&end=...`

### Chat & Tìm kiếm
- `POST /api/chat`, `POST /api/projects/{id}/chat` *(`DEV`, `ADMIN`)*
- `POST /api/projects/{projectId}/index`, `GET /api/projects/{projectId}/search/docs`, `GET /api/projects/{projectId}/search/nodes`

### Doc-Drift & Theo dõi định kỳ
- `POST /api/projects/{id}/drift/check` *(`DEV`, `ADMIN`)*
- `POST /api/projects/{projectId}/drift/classify`
- `GET /api/projects/{projectId}/drift-alerts` (cũng map `/api/v1/projects/{projectId}/drift-alerts`)
- `POST /api/projects/{projectId}/drift-alerts/{alertId}/update`
- `GET /api/drift/monitor/status`, `POST /api/drift/monitor/run` (cũng map `/api/v1/drift/monitor/...`; `run` yêu cầu `DEV`, `ADMIN`)

---

## 8. Cấu hình & Biến môi trường chính

Sao chép `.env.example` thành `.env` ở thư mục gốc (không commit `.env` lên Git):

| Nhóm | Biến tiêu biểu | Mặc định / Ghi chú |
| --- | --- | --- |
| Database | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `MYSQL_*` | MySQL 8.0 tại `localhost:3306`, DB `docs_portal` |
| Vector DB | `QDRANT_HOST`, `QDRANT_PORT` | `localhost:6333` |
| Nhóm 2.1 | `GROUP21_BASE_URL`, `GROUP21_API_KEY`, `GROUP21_POLL_INTERVAL_MS`, `GROUP21_POLL_TIMEOUT_MS` | Mặc định trỏ `http://localhost:3000` (`mock-2.1`) |
| LLM | `LLM_API_KEY`, `LLM_MODEL` | Google Gemini (`gemini-3.5-flash-lite`) |
| Embedding | `EMBEDDING_PROVIDER`, `EMBEDDING_BASE_URL`, `EMBEDDING_MODEL`, `EMBEDDING_DIMENSION` | `fake` \| `ollama` \| `openai` (mặc định `fake`) |
| Doc-Drift | `DRIFT_PROMPT_VERSION`, `DRIFT_PREFILTER_ENABLED`, `DRIFT_MONITOR_ENABLED`, `DRIFT_MONITOR_CRON`, `DRIFT_MONITOR_ZONE` | Cron mặc định `0 0 0 * * *` (`Asia/Ho_Chi_Minh`) |
| Security | `JWT_SECRET`, `JWT_EXPIRATION_MS`, `BOOTSTRAP_ADMIN_*` | Dùng secret ≥ 32 ký tự |
| Frontend | `VITE_API_URL` | `http://localhost:8080` |

---

## 9. Chạy nhanh môi trường phát triển

1. **Khởi động MySQL & Qdrant:**
   ```bash
   docker compose up -d
   ```
2. **Khởi động `mock-2.1` (cổng `3000`):** *(bỏ qua nếu `GROUP21_BASE_URL` trỏ API Nhóm 2.1 thật)*
   ```bash
   cd mock-2.1 && npm install && node server.js
   ```
3. **Khởi động Backend (cổng `8080`, profile `dev` để tự seed tài khoản mẫu & dữ liệu `TodoAppCloud`):**
   ```powershell
   cd backend
   .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
   ```
   Tài khoản mẫu khi bật profile `dev`:
   - `dev_viewer` / `Viewer@123` (`VIEWER`)
   - `dev_user` / `Dev@123` (`DEV`)
   - `dev_admin` / `Admin@123` (`ADMIN`)
4. **Khởi động Frontend (cổng `5173`):**
   ```bash
   cd frontend && npm install && npm run dev
   ```

*(Lưu ý: Trên Windows cần `JAVA_HOME` trỏ tới JDK 21 hợp lệ. Có thể dùng `.\dev.ps1` để mở nhanh các tiến trình.)*

---

## 10. Tài liệu liên quan

- [README.md](../README.md) — Hướng dẫn cài đặt và quy ước nhóm.
- [api-contract.md](./api-contract.md) — Chi tiết giao tiếp API giữa Nhóm 2.1 ↔ Backend ↔ Frontend.
- [tien-do-tuan-4.md](./tien-do-tuan-4.md) — Tóm tắt tiến độ công việc tuần 4.
- [DEMO_SCRIPT.md](../DEMO_SCRIPT.md) — Kịch bản trình bày/demo hệ thống.
- `eval/` — Dữ liệu đánh giá tìm kiếm, Chat và Doc-Drift.
