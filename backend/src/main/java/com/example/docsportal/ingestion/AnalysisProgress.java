package com.example.docsportal.ingestion;

enum AnalysisProgress {
    QUEUED("queued", 0, "Đang chờ xử lý"),
    GROUP21("group21_analysis", 5, "Nhóm 2.1 đang phân tích mã nguồn"),
    SOURCE("source_sync", 65, "Đang đồng bộ mã nguồn"),
    INGESTION("ingestion", 80, "Đang nạp dữ liệu"),
    INDEXING("indexing", 95, "Đang lập chỉ mục"),
    COMPLETED("completed", 100, "Đã hoàn tất phân tích"),
    FAILED("failed", 0, "Phân tích thất bại");

    final String stage;
    final int percent;
    final String message;

    AnalysisProgress(String stage, int percent, String message) {
        this.stage = stage;
        this.percent = percent;
        this.message = message;
    }
}
