package com.example.docsportal.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class Group21HealthCheckRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(Group21HealthCheckRunner.class);

    private final Group21Client group21Client;
    private final AtomicBoolean healthy = new AtomicBoolean(false);

    public Group21HealthCheckRunner(Group21Client group21Client) {
        this.group21Client = group21Client;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean ok = group21Client.checkHealth();
        healthy.set(ok);
        if (!ok) {
            log.warn("Dịch vụ phân tích hiện không khả dụng khi khởi động. Các thao tác gọi API trực tiếp sẽ báo lỗi cho đến khi dịch vụ hoạt động lại.");
        }
    }

    public boolean isHealthy() {
        return healthy.get();
    }

    public String unavailabilityMessage() {
        return "Dịch vụ phân tích hiện không khả dụng; vui lòng thử lại sau hoặc dùng dữ liệu snapshot đã lưu.";
    }
}