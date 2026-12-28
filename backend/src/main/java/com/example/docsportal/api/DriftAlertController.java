package com.example.docsportal.api;

import com.example.docsportal.client.Group21ConfigException;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.code.DriftDiffException;
import com.example.docsportal.drift.DriftAlertService;
import com.example.docsportal.drift.DriftRefreshService;
import com.example.docsportal.dto.DriftAlertDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({
        "/api/projects/{projectId}/drift-alerts",
        "/api/v1/projects/{projectId}/drift-alerts"
})
public class DriftAlertController {

    private final DriftAlertService driftAlertService;
    private final DriftRefreshService driftRefreshService;

    public DriftAlertController(
            DriftAlertService driftAlertService,
            DriftRefreshService driftRefreshService
    ) {
        this.driftAlertService = driftAlertService;
        this.driftRefreshService = driftRefreshService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listAlerts(
            @PathVariable Long projectId,
            @RequestParam(required = false) String status
    ) {
        List<DriftAlertDto> alerts =
                driftAlertService.getAlertsByProject(
                        projectId, status
                );

        return ResponseEntity.ok(Map.of(
                "projectId", projectId,
                "count", alerts.size(),
                "alerts", alerts
        ));
    }

    @PostMapping("/{alertId}/dismiss")
    public ResponseEntity<Map<String, Object>> dismissMinorAlert(
            @PathVariable Long projectId,
            @PathVariable Long alertId
    ) {
        boolean dismissed = driftAlertService.dismissMinorAlert(projectId, alertId);
        if (!dismissed) {
            return ResponseEntity.status(404).body(Map.of(
                    "error", "Không tìm thấy cảnh báo thay đổi nhỏ đang mở để bỏ qua"
            ));
        }
        return ResponseEntity.ok(Map.of(
                "projectId", projectId,
                "alertId", alertId,
                "status", "DISMISSED"
        ));
    }

    @PostMapping("/dismiss-minor")
    public ResponseEntity<Map<String, Object>> dismissAllMinorAlerts(
            @PathVariable Long projectId
    ) {
        int dismissedCount = driftAlertService.dismissAllMinorAlerts(projectId);
        return ResponseEntity.ok(Map.of(
                "projectId", projectId,
                "dismissedCount", dismissedCount,
                "status", "DISMISSED"
        ));
    }

    @PostMapping("/{alertId}/update")
    public ResponseEntity<?> updateAlert(
            @PathVariable Long projectId,
            @PathVariable Long alertId
    ) {
        try {
            return ResponseEntity.accepted().body(
                    driftRefreshService.startAsyncRefresh(projectId, alertId)
            );
        } catch (DriftDiffException ex) {
            return ResponseEntity.status(ex.getHttpStatus()).body(Map.of(
                    "error_code", ex.getErrorCode(),
                    "error", ex.getMessage(),
                    "message", ex.getMessage()
            ));
        } catch (Group21JobFailedException ex) {
            var info = DriftRefreshService.classifyUpdateFailure(ex);
            return ResponseEntity.status(502).body(Map.of(
                    "error_code", info.errorCode(),
                    "error", info.errorMessage(),
                    "message", info.errorMessage()
            ));
        } catch (Group21ConfigException ex) {
            var info = DriftRefreshService.classifyUpdateFailure(ex);
            return ResponseEntity.status(503).body(Map.of(
                    "error_code", info.errorCode(),
                    "error", info.errorMessage(),
                    "message", info.errorMessage()
            ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error_code", "INVALID_REQUEST",
                    "error", ex.getMessage(),
                    "message", ex.getMessage()
            ));
        } catch (IllegalStateException ex) {
            return ResponseEntity.status(409).body(Map.of(
                    "error_code", "CONFLICT",
                    "error", ex.getMessage(),
                    "message", ex.getMessage()
            ));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ResponseEntity.status(503).body(Map.of(
                    "error_code", "UPDATE_INTERRUPTED",
                    "error", "Tiến trình cập nhật bị gián đoạn.",
                    "message", "Tiến trình cập nhật bị gián đoạn."
            ));
        } catch (Exception ex) {
            var info = DriftRefreshService.classifyUpdateFailure(ex);
            return ResponseEntity.status(500).body(Map.of(
                    "error_code", info.errorCode(),
                    "error", info.errorMessage(),
                    "message", info.errorMessage()
            ));
        }
    }

    @GetMapping("/{alertId}/update-status")
    public ResponseEntity<?> getUpdateStatus(
            @PathVariable Long projectId,
            @PathVariable Long alertId
    ) {
        try {
            return ResponseEntity.ok(
                    driftRefreshService.getUpdateStatus(projectId, alertId)
            );
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.status(404).body(Map.of(
                    "error_code", "NOT_FOUND",
                    "error", ex.getMessage(),
                    "message", ex.getMessage()
            ));
        }
    }
}
