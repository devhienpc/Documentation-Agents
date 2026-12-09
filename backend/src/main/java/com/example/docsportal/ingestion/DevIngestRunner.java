package com.example.docsportal.ingestion;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

// Chạy thử luồng gọi mock-2.1 và nạp dữ liệu vào MySQL khi bật app (xong thì tắt/xóa)
@Configuration
public class DevIngestRunner {

    //@Bean
    CommandLineRunner runMockIngest(AnalysisJobService analysisJobService) {
        return args -> {
            Long projectId = analysisJobService.runAndIngest(
                    "https://github.com/example/demo-repo.git",
                    "demo-repo",
                    "main",
                    "a1b2c3d4e5f678901234567890abcdef12345678"
            );
            System.out.println("Done mock ingest, projectId = " + projectId);
        };
    }
}