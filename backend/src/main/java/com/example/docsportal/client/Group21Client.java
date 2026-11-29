package com.example.docsportal.client;

import com.example.docsportal.dto.JobResult;
import org.springframework.stereotype.Component;

/**
 * Client gọi HTTP API sang dịch vụ của Nhóm 2.1 (sử dụng header X-API-Key).
 */
@Component
public class Group21Client {

    /**
     * Gửi yêu cầu phân tích repository tới Nhóm 2.1 (POST /api/v1/docs/analyze).
     *
     * @param repoUrl đường dẫn GitHub repository
     * @return job_id được trả về
     */
    public String analyze(String repoUrl) {
        // TODO: Gọi POST /api/v1/docs/analyze kèm header X-API-Key và trả về job_id
        throw new UnsupportedOperationException("TODO");
    }

    /**
     * Lấy trạng thái và kết quả job từ Nhóm 2.1 (GET /api/v1/docs/jobs/{jobId}).
     *
     * @param jobId mã job
     * @return kết quả JobResult
     */
    public JobResult getJob(String jobId) {
        // TODO: Gọi GET /api/v1/docs/jobs/{jobId} kèm header X-API-Key và parse sang JobResult
        throw new UnsupportedOperationException("TODO");
    }
}
