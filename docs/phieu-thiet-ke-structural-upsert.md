# Phiếu Thiết kế: Structural Upsert cho Luồng Cập nhật Doc-Drift (Tuần sau)

**Ngày lập:** 28/12/2026  
**Phạm vi:** `DriftSnapshotService`, `DriftRefreshService`, `DriftIncrementalIngestionService`, `DriftUpdateRepository`, `IngestionRepository`  
**Mục tiêu:** Thay thế giả định "cấu trúc mã nguồn không đổi" hiện tại bằng cơ chế **Structural Upsert** để cập nhật tăng dần an toàn ngay cả khi commit mới **thêm hàm/file, xóa hàm/file, đổi tên hoặc đổi số dòng (`start_line`/`end_line`) và mapping `doc ↔ node`**.

---

## 1. Phân tích hiện trạng (dựa trên mã nguồn đang chạy)

### 1.1 `DriftSnapshotService.java`
Hiện chỉ hỗ trợ kịch bản **sửa thân hàm, không thay đổi tập node/mapping**:
- **`copyUnchangedStructure(projectId, baseSha, headSha)`**:
  - Khóa project tại `baseSha` bằng `driftAlertRepository.lockProjectAtBase(...)`.
  - Sao chép nguyên si toàn bộ `code_map_node_snapshots` và `doc_source_nodes` từ `baseSha` sang `headSha`.
  - Kiểm tra cứng: `headNodes == baseNodes` và `headMappings == baseMappings` (nếu lệch sẽ ném `IllegalStateException("Snapshot count mismatch")`).
- **`validateUnchangedStructure(...)`**:
  - Yêu cầu tập `node_id` trong `changedFiles` của `result.codeMap()` phải **khớp 1-1** với `code_map_node_snapshots` ở `baseSha` (`expectedNodeIds.equals(actualNodeIds)`).
  - Nếu có node mới hoặc node bị xóa → ném `IllegalStateException("New or missing node: ...")`.
  - Kiểm tra `file_path` không đổi (không bắt `start_line`/`end_line` nhưng cũng không cập nhật lại `start_line`/`end_line` mới vào snapshot!).
  - Kiểm tra tập `source_node_ids` của tài liệu phải giống hệt `baseSha` (`Document mappings changed`).
- **`validateUpdatedDocuments(...)`**:
  - Bắt buộc tập `doc_id` trả về (trừ `doc_overview`) phải **khớp 1-1** với tập `doc_id` liên kết ở `baseSha` (`Updated document coverage mismatch`).

### 1.2 `DriftRefreshService.java`
- Hiện đã chuyển sang cơ chế bất đồng bộ (`startAsyncRefresh` → HTTP `202` + `GET /update-status`), lưu `analysis_jobs.status = 'processing'` và `drift_alerts.status = 'UPDATING'` + `update_job_id`, hỗ trợ phục hồi khi khởi động lại qua `DriftUpdateRecoveryInitializer`.
- Tuy nhiên phần áp dụng thay đổi vẫn ràng buộc chặt vào `DriftSnapshotService`:
  - Chặn khi có > 1 cảnh báo `MAJOR_DRIFT` mở (`Other open alerts require batch refresh`).
  - Lọc `changedFiles` theo các file gắn với `docId` của cảnh báo ở `baseSha` (chưa xử lý được file mới tạo/xóa/rename).
  - `copyUnchangedStructure` không cập nhật `code_map_nodes` và `node_calls` hiện hành của project (chỉ copy bảng snapshot + mapping và cập nhật `documents`, `doc_specs`, `source_commit_sha`).
  - Khi kiểm tra `indexingService.indexProject(projectId, headSha)`: giả định `stats.totalDocuments() == documentCount` cố định (không tính document mới tạo hoặc bị đánh dấu đã xóa).

### 1.3 Hạn chế cần giải quyết
| Tình huống thay đổi ở commit mới | Hành vi hiện tại | Rủi ro / Lỗi |
| --- | --- | --- |
| Thêm hàm mới trong file cũ | `validateUnchangedStructure` ném lỗi | Không cập nhật được tài liệu dù diff hợp lệ |
| Xóa hàm hoặc xóa file | `New or missing node` / `Missing changed source file` | Không xóa được node/doc cũ và fail sync source |
| Đổi tên hàm (`node_id` mới) hoặc đổi tên/move file | `Unexpected or duplicate node` | Bị kẹt phải phân tích lại toàn bộ repo |
| Thay đổi số dòng (`start_line`, `end_line`) ở hàm kế cận | Snapshot `headSha` giữ nguyên số dòng `baseSha` | Trích dẫn dòng code và `CodeViewer` bị lệch dòng |
| Thay đổi đồ thị gọi hàm (`calls`) | `node_calls` chưa được đồng bộ ở luồng refresh | `NodeController` và `expand-calls` trả dữ liệu cũ |
| Nhiều cảnh báo `MAJOR_DRIFT` cùng commit | Chặn `Other open alerts require batch refresh` | Phải chạy full re-analyze tốn chi phí |

---

## 2. Thiết kế Structural Upsert

### 2.1 Nguyên tắc cốt lõi
1. **Tập bất biến theo commit (`immutable snapshots`):** Giữ nguyên toàn bộ dòng của `baseSha` trong `code_map_node_snapshots` và `doc_source_nodes` để đảm bảo khả năng đối chiếu/rollback.
2. **Idempotent & Atomic theo batch `(projectId, baseSha, headSha)`:** Toàn bộ bước apply (snapshot + `code_map_nodes` + `node_calls` + `documents` + `doc_specs` + `doc_source_nodes` + `projects.latest_commit_sha` + đóng alerts) chạy trong 1 transaction; nếu thất bại thì hoàn nguyên về `OPEN` và giữ nguyên dữ liệu `baseSha`.
3. **Phân vùng theo `affectedFiles = oldPaths ∪ newPaths`:** Chỉ thay thế các node/mapping/document thuộc phạm vi file thay đổi (bao gồm file bị xóa/đổi tên), giữ nguyên phần không chạm tới.
4. **Hợp nhất `doc_overview` riêng biệt:** Vẫn bảo tồn `doc_overview` (hoặc đánh dấu stale nhẹ khi số module/endpoint thay đổi) nếu Nhóm 2.1 không gửi lại.

### 2.2 Schema bổ sung (dự kiến migration `V16`)
Tận dụng tối đa schema `V1`–`V15` hiện tại; chỉ cân nhắc bổ sung cột kiểm soát vòng đời nếu cần:
- `documents`:
  - `is_archived TINYINT(1) NOT NULL DEFAULT 0` *(đánh dấu mềm cho tài liệu của hàm/file đã bị xóa thay vì xóa cứng ngay, tránh làm hỏng lịch sử chat/citation cũ).*
- `analysis_jobs`:
  - `apply_mode VARCHAR(32) NULL` (`'full'` | `'incremental_strict'` | `'structural_upsert'`).

*(Không cần thay đổi khóa chính/unique key của `code_map_node_snapshots`, `doc_source_nodes`, `code_map_nodes`, `node_calls` — cột `node_id` đã mở rộng `VARCHAR(350)` ở `V14` và `doc_id` lên `VARCHAR(300)` ở `V15`.)*

### 2.3 Luồng thuật toán `StructuralUpsertService` (6 bước)

```mermaid
flowchart TD
    A["1. Phân loại phạm vi file (added / modified / deleted / renamed)"] --> B["2. Đồng bộ source_files (bỏ qua check tồn tại cho file deleted)"]
    B --> C["3. Tính diff cấu trúc node (addedNodes, updatedNodes, removedNodes)"]
    C --> D["4. Dựng snapshot headSha = (baseSha - removedFiles) ∪ headResult.codeMap"]
    D --> E["5. Upsert code_map_nodes & node_calls (rebuild outgoing edges của affectedNodes)"]
    E --> F["6. Upsert documents / doc_specs / doc_source_nodes & archive deletedDocs"]
    F --> G["7. Cập nhật project commit, lập chỉ mục Qdrant theo delta & đóng batch alerts"]
```

Chi tiết từng bước:
1. **Phân loại phạm vi file (`FileChangeSet`):**
   - Dùng `GitDiffParser.parseUnifiedDiff` (đã có) để tách rõ:
     - `addedFiles`, `modifiedFiles`, `deletedFiles`, `renamedFiles (oldPath → newPath)`.
   - `sourceFilesToVerify = addedFiles ∪ modifiedFiles ∪ newPaths(renamedFiles)`.
   - **Khắc phục lỗi cũ:** Không yêu cầu `file_path` của `deletedFiles` hoặc `oldPath` phải tồn tại trong `source_files` của `headSha`.
2. **Kiểm tra dữ liệu đầu vào (`validateStructuralPayload`):**
   - Cho phép tập `node_id` của `headSha` khác `baseSha`, **nhưng bắt buộc:**
     - `result.commitSha` khớp `headSha`, `result.status` là `done`/`completed`.
     - Không có `node_id` trùng lặp trong `result.codeMap()`.
     - Mọi `node` trả về đều nằm trong `sourceFilesToVerify` (tránh ghi đè ngoài phạm vi).
     - Mọi `source_node_ids` của mỗi `DocumentDto` đều tồn tại trong tập `finalHeadNodes = (baseNodes \ removedFileNodes) ∪ result.codeMap()`.
     - Kiểm tra nội dung không rỗng (`title`, `markdown`, `spec.key`).
3. **Dựng Snapshot `headSha` (`upsertSnapshotForHead`):**
   - Xóa tạm nếu có snapshot dở dang của `headSha` (chỉ khi `projects.latest_commit_sha = baseSha`).
   - Sao chép từ `baseSha` sang `headSha` **nhưng loại trừ** các `file_path` thuộc `modifiedFiles ∪ deletedFiles ∪ oldPaths(renamedFiles)`.
   - Bulk upsert toàn bộ `result.codeMap()` vào `code_map_node_snapshots` với `commit_sha = headSha` (cập nhật đủ `name`, `file_path`, `start_line`, `end_line` mới!).
   - Tương tự với `doc_source_nodes`: sao chép các dòng của `baseSha` mà `doc_id` không nằm trong `affectedDocIds`, sau đó chèn toàn bộ `(projectId, headSha, doc.docId, nodeId)` từ `result.documents()`.
4. **Đồng bộ `code_map_nodes` và `node_calls` hiện hành:**
   - Xóa `node_calls` có `caller_node_id` thuộc `removedNodeIds ∪ updatedNodeIds`.
   - Upsert `addedNodes ∪ updatedNodes` vào `code_map_nodes`.
   - Xóa `removedNodes` khỏi `code_map_nodes` (và cập nhật `callee_pk = NULL, analysis_status = 'unparsed'` cho các cạnh còn gọi tới node đã xóa).
   - Chèn lại `node_calls` mới từ `node.calls()` của `result.codeMap()` và resolve `caller_pk`/`callee_pk`.
5. **Upsert `documents` & `doc_specs`:**
   - Với mỗi `doc` trong `result.documents()` (bỏ qua `doc_overview`):
     - `upsertDocument(...)` + thay thế `doc_specs` + đặt `source_commit_sha = headSha, is_stale = 0, is_archived = 0`.
   - Với các `doc_id` ở `baseSha` thuộc `deletedFiles` / `removedNodes` mà không còn xuất hiện ở `headSha`:
     - Đặt `is_archived = 1, is_stale = 0, stale_reason = 'Mã nguồn liên quan đã bị xóa ở commit ' || shortHead` (và xóa chunks của doc đó trên Qdrant để chat không trích dẫn hàm đã xóa).
6. **Batch Refresh & Re-index Qdrant:**
   - Cho phép nhận `alertIds: List<Long>` cùng `(baseSha, headSha)` thay vì chỉ 1 `alertId` duy nhất.
   - Đánh dấu tất cả `alertIds` sang `UPDATING` cùng 1 `update_job_id`, áp dụng chung một lần `Structural Upsert`, lập chỉ mục Qdrant theo `affectedDocIds` (cộng xóa vector của `archivedDocIds`) rồi mới chuyển toàn bộ sang `RESOLVED`.

---

## 3. Kế hoạch chuyển đổi an toàn (Feature Flag)

- Thêm cờ cấu hình `drift.refresh.mode`:
  - `strict` *(mặc định hiện tại)*: giữ nguyên `DriftSnapshotService.validateUnchangedStructure` cho các ca chỉ sửa thân hàm.
  - `structural_upsert`: chuyển sang `StructuralUpsertService` khi phát hiện có node/file thêm-xóa-đổi tên hoặc khi bật mặc định sau khi qua test.
- **Chiến lược fallback:** Nếu Nhóm 2.1 không trả đủ `code_map` cho file bị chạm hoặc `diff` bị `DIFF_TRUNCATED`, chuyển sang gợi ý/kích hoạt **Full Re-analyze** thay vì ép upsert gây lệch dữ liệu.

---

## 4. Rủi ro & Biện pháp kiểm soát

| Rủi ro | Biện pháp kiểm soát |
| --- | --- |
| Rename file nhưng parser `git diff -M` không nhận diện | So khớp thêm theo `file_path` cũ/mới; `deletedFiles` + `addedFiles` vẫn tạo kết quả cuối cùng đúng |
| Orphan `node_calls` trỏ tới hàm đã xóa | Cho phép `callee_pk = NULL`, đánh dấu `unparsed` (đúng quy ước `api-contract.md`) |
| Lệch giữa MySQL và Qdrant khi lỗi giữa chừng | Thực hiện `markJobDone` + `resolveAlerts` sau khi `indexingService.indexProject` xác nhận không có `failedDocs`; lỗi thì rollback MySQL & hoàn nguyên alert về `OPEN` |
| Xóa cứng tài liệu làm gãy trích dẫn chat cũ | Dùng `is_archived = 1` thay vì `DELETE FROM documents` |
| Xung đột cập nhật song song cùng project | Khóa `projects` bằng `SELECT ... FOR UPDATE` trong transaction ngắn khi claim job và khi commit snapshot mới |

---

## 5. Danh sách kiểm thử đề xuất cho Tuần sau

1. **Unit test `StructuralUpsertPlanner`**: thêm node, xóa node, đổi tên file, dịch chuyển `start_line`/`end_line`, duplicate `node_id`.
2. **Integration test (H2 + MySQL)**:
   - Commit thêm 1 hàm mới trong `server/routes/auth.js` → `code_map_node_snapshots` của `headSha` tăng 1 dòng, `baseSha` giữ nguyên số dòng cũ.
   - Commit xóa 1 file/hàm → `documents.is_archived = 1`, `source_files` sync không fail, `baseSha` giữ nguyên.
   - Commit rename file → cập nhật đúng `file_path` mới và mapping `doc_source_nodes`.
   - Batch refresh 2+ cảnh báo `MAJOR_DRIFT` cùng cặp `(baseSha, headSha)` → dùng chung 1 `update_job_id`, tất cả chuyển sang `RESOLVED`.
   - Lỗi ở bước indexing → rollback toàn bộ snapshot/documents/project, toàn bộ cảnh báo trong batch quay về `OPEN` kèm `error_code` và `error_message`.
3. **Kiểm tra hồi quy:** Giữ nguyên toàn bộ `eval/drift_cases*.json`, `eval/patches*`, và test `DriftUpdateServiceIntegrationTest` / `DriftAlertServiceTest`.
