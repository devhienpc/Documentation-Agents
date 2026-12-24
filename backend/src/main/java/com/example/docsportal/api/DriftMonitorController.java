package com.example.docsportal.api;

import com.example.docsportal.drift.DriftScheduledMonitorService;
import com.example.docsportal.drift.DriftScheduledMonitorService.MonitorRunSummary;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Endpoint xem trạng thái cron theo dõi commit mới và kích hoạt chạy thủ công để kiểm thử.
 */
@RestController
@RequestMapping({
        "/api/drift/monitor",
        "/api/v1/drift/monitor"
})
public class DriftMonitorController {

    private final DriftScheduledMonitorService monitorService;

    public DriftMonitorController(DriftScheduledMonitorService monitorService) {
        this.monitorService = monitorService;
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", monitorService.isEnabled());
        body.put("cron", monitorService.getCronExpression());
        body.put("zone", monitorService.getTimeZone());
        body.put("running", monitorService.isRunning());
        body.put("lastSummary", monitorService.getLastSummary());
        return ResponseEntity.ok(body);
    }

    @PostMapping("/run")
    public ResponseEntity<MonitorRunSummary> runNow() {
        return ResponseEntity.ok(monitorService.checkAllTrackedProjects());
    }
}
