package com.example.docsportal.api;

import com.example.docsportal.client.Group21HealthCheckRunner;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Controller kiểm tra trạng thái hoạt động của backend.
 */
@RestController
@RequestMapping("/api")
public class HealthController {

    private final Group21HealthCheckRunner group21Health;

    public HealthController(Group21HealthCheckRunner group21Health) {
        this.group21Health = group21Health;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        if (group21Health.isHealthy()) {
            return Map.of("status", "ok", "group21", "available");
        }
        return Map.of("status", "ok", "group21", "unavailable", "message", group21Health.unavailabilityMessage());
    }
}
