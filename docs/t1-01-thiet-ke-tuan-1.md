# Phiếu thiết kế Tuần 1 — T1-01

## Cấu hình và luồng xử lý

- Bật Gemini qua `EMBEDDING_PROVIDER=gemini`, `EMBEDDING_MODEL=gemini-embedding-001` và `EMBEDDING_DIMENSION=768`. Ứng dụng mặc định dùng `fake` khi chưa chọn provider. Profile test tiếp tục dùng `fake`.
- Gemini gọi `batchEmbedContents` và gửi `outputDimensionality` cho từng văn bản. Dùng `EMBEDDING_API_KEY` khi được cấu hình, nếu rỗng thì dùng `LLM_API_KEY`. Kiểm tra số lượng, kích thước và giá trị vector trước khi đưa vào Qdrant.
- Bật mặc định `fallback-markdown`, `context-prefix` và `expand-calls` cho tìm kiếm. Dùng `drift_v3` cho phân loại drift.

## Chuyển collection Qdrant

`IndexingService` kiểm tra chiều collection trước khi truy vấn hash của các chunk đã lưu. Nếu chiều khác, `QdrantVectorStore` xóa collection cũ và tạo lại collection Cosine. Collection mới rỗng nên lần index tiếp theo sẽ nhúng lại toàn bộ chunk của project và commit đang xử lý.

`docs_chunks` là collection dùng chung. Chạy thử nghiệm trên Qdrant riêng vì việc chuyển chiều sẽ xóa điểm của mọi project và commit trong collection. Khi chuyển môi trường dùng chung, lập chỉ mục lại các project và commit đang phục vụ.

## Kiểm thử và nghiệm thu

- Chạy test backend bằng `mvnw.cmd -o test`. Test HTTP giả lập kiểm tra payload Gemini, thứ tự vector, ưu tiên API key và lệnh tạo lại collection khi chuyển 128 → 768.
- Chạy từ thư mục `backend` bằng `mvnw.cmd "-Dspring-boot.run.profiles=eval" spring-boot:run`. Profile `eval` đọc snapshot `eval/raw_results/raw_result_58629bb.json` tại commit `58629bb3d8713716511c1c59263c3f8c86816474`, dùng bộ câu hỏi `eval/questions.json` và collection nghiệm thu riêng.
- Profile `eval` dùng ngưỡng 1.200 ký tự/chunk, giãn nhịp gửi Gemini ở mức 64 đầu vào/phút và tạm dừng drift monitor. `.env` cung cấp cấu hình embedding dùng chung và giữ nguồn MySQL, collection `docs_chunks`, ngưỡng 3.000 ký tự cho lần chạy thường.
- Để kiểm tra chuyển chiều, chạy trước với `fake` 128 chiều, sau đó chạy với Gemini 768 chiều trên cùng collection thử nghiệm, cùng bộ câu hỏi và cùng cấu hình chia đoạn. Kiểm tra log tạo lại collection và số chunk được nhúng mới.
- Xác nhận collection Cosine 768 chiều có hơn 700 điểm, gồm `doc_overview`, và không có HTTP 400 do lệch chiều. Mốc fake trong báo cáo ngày 23/12 là 0/18. Mục tiêu là Hit@5 ≥ 75%, tương đương ít nhất 14/18 nếu vẫn có 18 câu tính điểm.
- Ghi lần đo thực vào `eval/results/search_eval_gemini_real.md` cùng model, commit, số điểm và Hit@5.
