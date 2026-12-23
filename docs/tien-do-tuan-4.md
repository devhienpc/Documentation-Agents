# Tóm tắt tiến độ công việc tuần 4 (Dự án Docs Portal)

Thời gian: 12/12/2026 đến 18/12/2026  
Nhánh chính trên GitHub: `main` (`https://github.com/devhienpc/Documentation-Agents.git`)

Tuần 4 tập trung hoàn thiện luồng hỏi đáp nhiều file (Chat V2), tự động phân loại tài liệu lỗi thời khi mã nguồn thay đổi (Doc-Drift), bổ sung xác thực & phân quyền theo vai trò, và ghép nối toàn bộ các phần việc của thành viên lên nhánh `main`.

## 1. Nâng cấp tìm kiếm cho câu hỏi nối nhiều file (`search`)
- Phân tích số liệu baseline tuần 3 (`eval/results/search_tuning_20261216-215500.md`): nhóm `IDENTIFIER_IN_QUERY` chiếm `0/12` (`0% < 25%`) nên chưa cần triển khai tìm kiếm từ khóa/hybrid.
- Bổ sung mở rộng theo đồ thị gọi hàm 2 chiều (`search.expand-calls.enabled`, giới hạn độ sâu 1, chỉ theo lời gọi đã `resolved`, giữ `false` mặc định sau khi đo lại).
- Mở rộng `DocHit` (thêm `expanded`, giữ constructor cũ) và cập nhật `SearchFacade.formatContext` gắn nhãn rõ các đoạn mở rộng qua lời gọi hàm.

## 2. Dịch vụ phân loại Doc-Drift & bộ đo (`drift`, `eval`)
- Xây dựng giao ước dữ liệu `DriftInput`, `DriftResult`, `DriftStatus` (`no_change`, `minor`, `major_drift`) và `DriftClassifier`.
- Tạo system prompt `prompts/drift_v2.md` (tiếng Việt, kèm few-shot và chống chèn lệnh) và cài đặt `LlmDriftClassifier`: tiền lọc thay đổi rỗng/chỉ khoảng trắng, giới hạn kích thước theo ranh giới dòng, parse JSON chặt và thử lại 1 lần khi sai định dạng.
- Viết bộ đo `DriftEvaluator`, `DriftEvalRunner` và `EvalDriftInputBuilder` (tính độ chính xác, ma trận nhầm lẫn 3x3, tỷ lệ báo nhầm/bỏ sót và độ ổn định lặp).

## 3. Chat V2 & kiểm tra trích dẫn (`ai`)
- Nâng cấp Chat V2 với `prompts/v2.md`, vòng gọi công cụ nhiều bước (`ChatToolsService`), kiểm chứng trích dẫn file/số dòng (`CitationVerifier`) và chặn từ chối câu hỏi bẫy (`found: false`).
- Gắn kiểm soát truy cập theo vai trò (`ChatAccessGuard`) và lưu vết `user_id`, `model`, `prompt_version` vào `chat_messages`.

## 4. Xác thực, phân quyền RBAC & giao diện Web
- Backend bổ sung Spring Security + JWT, quản lý người dùng, profile `dev` tạo 3 tài khoản mẫu (`VIEWER`, `DEV`, `ADMIN`), API `GET /api/library` và xóa dự án (`DELETE /api/projects/{id}`).
- Frontend hoàn thiện trang Đăng nhập/Đăng ký (`LoginPage`, `RegisterPage`), Kho tài liệu (`LibraryPage`), bảo vệ route theo vai trò và hiển thị cảnh báo Chat V2.

## 5. Ghép nối & đồng bộ toàn hệ thống trên `main`
- Đánh số lại và hợp nhất các file Flyway migration (`V6`–`V10`), đồng bộ cấu hình/schema test H2 và khắc phục lỗi Lombok trên JDK 23 ở `JwtService` và `DevSampleUsersInitializer`.
- Nối `DriftClassificationService.classifyAndSave` vào `AnalysisJobService` khi phân tích commit mới, và thay dữ liệu cảnh báo mẫu trong `DocsPage.tsx` bằng API thật (`/api/v1/projects/{id}/drift-alerts?status=OPEN`).
