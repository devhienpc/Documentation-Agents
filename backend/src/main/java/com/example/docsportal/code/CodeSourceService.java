package com.example.docsportal.code;

import org.springframework.stereotype.Service;

/**
 * Service tải và cache mã nguồn gốc theo commit_sha để phục vụ trích dẫn và kiểm tra drift.
 */
@Service
public class CodeSourceService {

    /**
     * Tải hoặc cập nhật mã nguồn repository tại đúng commit_sha vào thư mục cache.
     *
     * @param repoUrl   URL repository
     * @param commitSha mã commit SHA
     */
    public void fetchSource(String repoUrl, String commitSha) {
        // TODO: Clone/checkout mã nguồn theo commit_sha vào code.cache-dir
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Đọc đoạn mã nguồn theo đường dẫn file và khoảng dòng.
     *
     * @param repoUrl   URL repository
     * @param commitSha mã commit SHA
     * @param filePath  đường dẫn file tương đối trong repo
     * @param startLine dòng bắt đầu (1-based)
     * @param endLine   dòng kết thúc (1-based)
     * @return nội dung mã nguồn trong khoảng dòng yêu cầu
     */
    public String readLines(String repoUrl, String commitSha, String filePath, int startLine, int endLine) {
        // TODO: Đọc file từ cache theo commit_sha và trả về các dòng [startLine..endLine]
        throw new UnsupportedOperationException("TODO");
    }
}
