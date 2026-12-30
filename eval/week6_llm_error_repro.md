# Tuần 6 — Tái hiện & Phân tích lỗi gọi LLM phía Backend (`Chat báo lỗi tham số khi mất mạng`)

- **Phụ trách:** Vân (Lỗi phía AI và Chat)
- **Phạm vi kiểm tra:** `GeminiLLMClient.java`, `ChatAgentService.java`, `ChatToolsService.java`, `ChatController.java`

---

## 1. Luồng xử lý cũ trước khi sửa

Khi người dùng gửi câu hỏi qua `POST /api/chat` hoặc `POST /api/projects/{id}/chat`:

```text
ChatController.executeChat()
  └─> ChatAgentService.ask() -> askWithTools() / askV1()
        └─> GeminiLLMClient.chatWithUsage()
              └─> RestClient.post("/models/{model}:generateContent")
```

### Các lỗi đang xảy ra khi mất mạng / chặn đường ra ngoài / LLM lỗi

| Tình huống | Ngoại lệ thực tế phát sinh ở code cũ | Nơi bắt lỗi cũ | HTTP Status & Payload trả về cũ |
|---|---|---|---|
| **Backend mất đường ra ngoài / không phân giải được DNS / bị chặn tường lửa** (`UnknownHostException`, `ConnectException`) | `RestClient` ném `org.springframework.web.client.ResourceAccessException` (bọc `UnknownHostException` / `ConnectException`). `GeminiLLMClient` **chỉ bắt `RestClientResponseException`**, không bắt `ResourceAccessException`. | Không có `GlobalExceptionHandler`; `ChatController` chỉ bắt `IllegalArgumentException` (400) và `IllegalStateException` (502). Rơi xuống `/error` mặc định của Spring Boot. | **HTTP 500 Internal Server Error** (hoặc bị frontend / nhánh lỗi tham số diễn giải nhầm khi không có `code` chuẩn), **không có mã `LLM_UNAVAILABLE`**, **không có `requestId`**. |
| **Gọi Gemini quá thời gian chờ** (`HttpTimeoutException`, `SocketTimeoutException`, `TimeoutException`) | `RestClient.builder().build()` **không đặt `connectTimeout` / `readTimeout`**, nên request có thể treo rất lâu tới khi socket OS cắt hoặc frontend abort (60s). Nếu socket timeout, ném `ResourceAccessException` không được bắt. | Rơi xuống `/error` mặc định (không phân loại). | **HTTP 500** hoặc frontend tự cắt timeout, **không có mã `LLM_TIMEOUT` (504)** và **không retry**. |
| **Bị giới hạn tần suất (HTTP 429)** hoặc **Gemini 503** | `GeminiLLMClient` bắt `RestClientResponseException`, retry cứng `MAX_RETRIES = 2` (hardcode, không cấu hình qua `application.yml`, sleep cứng `15s * attempt`), sau đó ném `IllegalStateException("Lỗi gọi Gemini API... (HTTP 429)...")`. | `ChatController.@ExceptionHandler(IllegalStateException.class)` | **HTTP 502 Bad Gateway** với `{"error": "...", "message": "..."}` — bị gộp chung vào 502, **lộ raw response body**, **không trả mã `RATE_LIMITED` (429)** và không đọc header `Retry-After`. |
| **LLM trả sai định dạng JSON** | Trong `GeminiLLMClient`, `objectMapper.readTree(raw)` lỗi -> ném `IllegalStateException`. Trong `ChatAgentService.parseAndRepairJson` (v1), thiếu trường `answer`/`found` hoặc `answer` rỗng từng ném `IllegalArgumentException` nội bộ; trong `askWithTools` (v2/v3), nếu model liên tục trả chuỗi không phải JSON, vòng lặp chạy hết `MAX_LLM_STEPS` rồi âm thầm trả `found=false` (`NOT_FOUND_MSG`) thay vì báo lỗi mô hình. | `ChatController` bắt `IllegalArgumentException` -> **HTTP 400 Bad Request (`"Tham số câu hỏi không hợp lệ"`)** cho bất kỳ `IllegalArgumentException` nào thoát ra! | Sai bản chất: lỗi từ phía AI/hệ thống có thể rơi vào **400 Bad Request (lỗi tham số)** hoặc bị nuốt thành `found=false`, **không có mã `LLM_BAD_OUTPUT` (502)**. |
| **Mất câu hỏi của người dùng khi lỗi** | `ChatController.executeChat()` gọi `persist(...)` **SAU** khi `chatAgentService.ask(...)` trả về thành công (`ChatController.java:118-126`). | Không lưu khi `ask(...)` ném ngoại lệ. | Tin nhắn `user` **bị mất hoàn toàn** khỏi bảng `chat_messages` mỗi khi gọi LLM thất bại. |
| **Lỗi công cụ giữa chừng (Vector DB / đọc code gốc)** | `ChatToolsService.timTrongTaiLieuVaMaNguon()` chỉ bắt lỗi `docSearchService` nhưng nuốt im lặng (không thông báo cho LLM); `documentSource.loadNodes()`, `sourceFileRepository.searchContent()`, `xemFileLienKetTheoMucTieu()`, `docLaiDongCodeGoc()` chưa bọc `try/catch` riêng từng công cụ. | Outer catch trong `chayCongCu()` trả chuỗi lỗi chung chung hoặc làm rỗng toàn bộ kết quả của bước đó. | Làm gián đoạn thông tin khi một nguồn dữ liệu (Qdrant/DB) tạm thời gặp sự cố. |

---

## 2. Nguyên nhân gốc rễ

1. **Chưa có ngoại lệ miền riêng cho LLM (`LLMException` + mã lỗi chuẩn):** `GeminiLLMClient` dùng `IllegalStateException` cho mọi lỗi HTTP/parse và bỏ sót hoàn toàn `ResourceAccessException` (lỗi mạng/timeout).
2. **`@ExceptionHandler(IllegalArgumentException.class)` ở `ChatController` trả 400 cho mọi `IllegalArgumentException`:** Bất kỳ lỗi nội bộ nào không phải lỗi nhập liệu (hoặc bị ném nhầm thành `IllegalArgumentException`) đều bị ép thành `400 Bad Request` ("Tham số câu hỏi không hợp lệ").
3. **Thiếu cấu hình timeout/retry trong `application.yml`:** `RestClient` dùng cấu hình mặc định không đặt timeout; `MAX_RETRIES` bị hardcode trong `GeminiLLMClient`.
4. **Thứ tự lưu `chat_messages` sai:** Lưu cả `user` và `assistant` sau khi gọi LLM xong, khiến mọi lỗi mạng/timeout/429 đều làm mất câu hỏi người dùng trong lịch sử.

---

## 3. Hướng khắc phục triển khai trong Tuần 6

1. Tạo `LLMErrorCode` và `LLMException` phân loại rõ 4 mã lỗi:
   - `LLM_UNAVAILABLE` -> `503 Service Unavailable`
   - `LLM_TIMEOUT` -> `504 Gateway Timeout`
   - `RATE_LIMITED` -> `429 Too Many Requests`
   - `LLM_BAD_OUTPUT` -> `502 Bad Gateway`
2. Bổ sung `llm.timeout-seconds` (mặc định `30`) và `llm.max-retries` (mặc định `2`, giới hạn cứng) trong `application.yml`, chỉ retry cho lỗi tạm thời (`429`, `503`, timeout), không retry `400`/`401`.
3. Xử lý `LLMException` trả đúng HTTP status, định dạng JSON lỗi chung đã chốt với Nhi (`timestamp`, `status`, `code`, `message`, `request_id`, `path`, `details`), kèm header `Retry-After` và `details.retry_after_seconds` khi `RATE_LIMITED`, tuyệt đối không rơi vào `400`.
4. Bọc `try/catch` riêng cho từng công cụ trong `ChatToolsService` để chịu lỗi giữa chừng.
5. Lưu tin nhắn `user` vào `chat_messages` **trước** khi gọi `chatAgentService.ask(...)`.

### Định dạng JSON lỗi chung đã chốt (khớp frontend của Nhi)

```json
{
  "timestamp": "2026-12-31T02:12:40Z",
  "status": 503,
  "code": "LLM_UNAVAILABLE",
  "message": "Không kết nối được dịch vụ AI. Vui lòng kiểm tra kết nối mạng của máy chủ và thử lại.",
  "request_id": "req-8f3c2a1b",
  "path": "/api/chat",
  "details": {}
}
```

- Với `RATE_LIMITED` (`429`): trả thêm `details.retry_after_seconds` và HTTP header `Retry-After`.
- Với `VALIDATION_ERROR` (`400`, ví dụ câu hỏi rỗng): trả thêm `details.field` (ví dụ `"question"`).
