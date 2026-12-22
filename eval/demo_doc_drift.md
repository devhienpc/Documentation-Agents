\# Kịch bản demo Doc-Drift



\## 1. Chuẩn bị



\- Khởi động MySQL, Qdrant, Backend và Frontend.

\- Repository: NhuPhuc205/TodoAppCloud.

\- Base commit: 58629bb3d8713716511c1c59263c3f8c86816474.

\- Dữ liệu phân tích gốc: 188 nodes, 189 documents.



\## 2. Các ca demo



| Case | Thay đổi | Kết quả mong đợi |

|---|---|---|

| D05 | Đổi tên biến cục bộ | minor |

| D09 | Thêm file ghi chú không có tài liệu ánh xạ | no\_change |

| D01 | Đổi thời hạn JWT từ 7d thành 1d | major\_drift |



\## 3. Trình tự thực hiện



1\. Mở dự án TodoAppCloud trên giao diện.

2\. Kiểm tra dự án đang ở base commit.

3\. Phân tích D05 và kiểm tra kết quả minor.

4\. Phân tích D09 và kiểm tra kết quả no\_change.

5\. Phân tích D01 và kiểm tra kết quả major\_drift.

6\. Kiểm tra tài liệu signToken bị đánh dấu lỗi thời.

7\. Nhấn nút Cập nhật.

8\. Backend gọi nhóm 2.1 với changed\_files.

9\. Nạp tài liệu mới và đồng bộ source, snapshot.

10\. Kiểm tra tài liệu đã mô tả thời hạn token 1d.

11\. Kiểm tra cảnh báo chuyển sang CLOSED.

12\. Kiểm tra project chuyển sang commit D01.



\## 4. Kết quả mong đợi sau cập nhật



\- Commit: c37b80797cee775d7b9e490816d10a6cc34663b2.

\- Tổng số node: 188.

\- Tổng số tài liệu: 189.

\- Cập nhật 4 tài liệu cấp hàm thuộc auth.js.

\- Bảo toàn overview.md và các tài liệu không liên quan.



\## 5. Phương án dự phòng



Nếu API nhóm 2.1 không phản hồi, sử dụng:



\- eval/raw\_results/raw\_result\_58629bb.json

\- eval/raw\_results/raw\_result\_D01.json



Trình bày dữ liệu trước và sau thay đổi từ hai file JSON,

đồng thời chạy integration test bằng raw result đã lưu.



Kết quả kiểm thử Backend đã xác nhận:

23 tests, 0 failures, 0 errors.



Phương án này kiểm chứng luồng xử lý Backend,

không thay thế kiểm thử API trực tiếp trên giao diện.

