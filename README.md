# docs-portal (Documentation Agents)

Cổng web xem tài liệu kỹ thuật và hỏi đáp mã nguồn. Hệ thống gọi HTTP API sang dịch vụ của **Nhóm 2.1** (Node.js) để nhận bộ tài liệu và bản đồ mã nguồn (`code_map`), lưu trữ vào MySQL + Qdrant, hiển thị tài liệu kèm sơ đồ Mermaid, và hỗ trợ chat hỏi đáp có trích dẫn `[file_path:start_line-end_line]`.

> **Lưu ý:** Đây là khung sườn (skeleton) của đồ án. Logic nghiệp vụ chưa được cài đặt (đánh dấu bằng `TODO`).

---

## Yêu cầu cài đặt

- **Java 21+** (JDK 21 trở lên)
- **Maven** (hoặc sử dụng Maven Wrapper `./mvnw` / `mvnw.cmd` có sẵn trong `backend/`)
- **Node.js 20+** và **npm**
- **Docker** và **Docker Compose**

---

## Cấu hình ban đầu

Sao chép file `.env.example` thành `.env` ở thư mục gốc và cập nhật các giá trị nếu cần:

```bash
cp .env.example .env
```

---

## Cách chạy từng thành phần

### 1. Chạy Database & Vector DB (Docker Compose)

```bash
docker compose up -d
```

- MySQL 8.0 chạy tại cổng `3306`
- Qdrant chạy tại cổng `6333`

### 2. Chạy Mock Server Nhóm 2.1 (`mock-2.1`)

```bash
cd mock-2.1
npm install
node server.js
```

Mock server lắng nghe tại `http://localhost:3000`.

### 3. Chạy Backend (Spring Boot)

```bash
cd backend
./mvnw spring-boot:run
# Hoặc trên Windows PowerShell:
.\mvnw.cmd spring-boot:run
```

Backend chạy tại `http://localhost:8080`. Kiểm tra healthcheck:
```bash
curl http://localhost:8080/api/health
```

#### Kích hoạt profile `dev` 
Chạy ứng dụng ở thư mục backend với profile `dev` để tự khởi tạo sẵn tài khoản mẫu cho 3 vai trò (`VIEWER`, `DEV`, `ADMIN`):

- **Windows (PowerShell / CMD):**
  ```powershell
  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev"
  ```

#### Tài khoản đăng nhập

- **Tài khoản mới đã tạo trên hệ thống:**
  - **Username:** `docs_admin`
  - **Email:** `docs_admin@local.test`
  - **Password:** `Docs@1234`
  - **Vai trò:** `ADMIN`
- **Tài khoản mẫu khởi tạo tự động khi chạy profile `dev`:**
  - `dev_viewer` / `Viewer@123` (`VIEWER`)
  - `dev_user` / `Dev@123` (`DEV`)
  - `dev_admin` / `Admin@123` (`ADMIN`)

#### Kích hoạt profile `mock`

- **Windows (PowerShell / CMD):**
  ```powershell
  .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=mock"
  
### 4. Chạy Frontend (React + Vite)

```bash
cd frontend
npm install
npm run dev
```

Frontend chạy tại `http://localhost:5173`.

---

## Sơ đồ thư mục

```text
docs-portal/
├── README.md
├── .gitignore
├── .env.example
├── docker-compose.yml
├── backend/                  # Spring Boot 3.x (Java 21, Maven, Flyway)
│   ├── pom.xml
│   └── src/
│       ├── main/java/com/example/docsportal/
│       │   ├── DocsPortalApplication.java
│       │   ├── client/       # Gọi API Nhóm 2.1 (Group21Client)
│       │   ├── ingestion/    # Nạp JSON vào DB
│       │   ├── code/         # Tải mã nguồn gốc theo commit_sha
│       │   ├── api/          # REST controller cho frontend
│       │   ├── search/       # Chunk, embedding, hybrid search
│       │   ├── ai/           # LLMClient, prompt, tool calling
│       │   ├── domain/       # Entity, repository
│       │   └── dto/          # DTO đọc JSON của 2.1
│       ├── main/resources/
│       │   ├── application.yml
│       │   └── db/migration/ # Flyway (V1__init.sql)
│       └── test/java/com/example/docsportal/
├── frontend/                 # React + Vite + TypeScript
│   └── src/
│       ├── pages/            # HomePage, DocsPage, ChatPage, DriftPage
│       ├── components/       # DocTree, MarkdownView, MermaidView, CodeViewer, ChatBox
│       ├── api/              # Client gọi backend
│       └── utils/            # Parse chuỗi [file:start-end]
├── mock-2.1/                 # Mock server giả lập API của 2.1, kèm result_1.json
├── prompts/                  # System prompt v1, v2, v3 (.md)
├── eval/                     # Câu hỏi kiểm thử, đáp án chuẩn, kết quả
└── docs/                     # ERD, hợp đồng API, biên bản họp
```

---

## Quy ước nhóm

1. **Không push thẳng vào `main`**: Mọi thay đổi phải thông qua Pull Request và có ít nhất **1 người duyệt** (review & approve).
2. **Đặt tên nhánh**:
   - Tính năng mới: `feat/<tên-tính-năng>` (ví dụ: `feat/group21-client`)
   - Sửa lỗi: `fix/<mô-tả-lỗi>` (ví dụ: `fix/citation-regex`)
3. **Quy ước commit**:
   - `feat: ...` (thêm tính năng)
   - `fix: ...` (sửa lỗi)
   - `docs: ...` (cập nhật tài liệu)
4. **Quản lý Flyway**: Chỉ **1 thành viên** được phân công quản lý số thứ tự file migration (`V1__...`, `V2__...`) để tránh xung đột schema.
5. **Bảo mật**: Tuyệt đối **không commit** file `.env` hoặc bất kỳ khóa API (`*.key`) nào lên Git.

---

## Ghi chú phiên bản cần kiểm tra lại

- `spring-boot-starter-parent`: đang đặt `3.4.1` (cần kiểm tra bản ổn định mới nhất khi nhóm bắt đầu code).
- `qdrant/qdrant:latest` trong `docker-compose.yml`: nên ghim version cụ thể (ví dụ `v1.12.x`) khi triển khai chính thức.
- Frontend dependencies (`react`, `react-router-dom`, `react-markdown`, `mermaid`): kiểm tra tương thích khi cài đặt bằng `npm install`.
