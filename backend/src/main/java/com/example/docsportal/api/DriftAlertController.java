
package com.example.docsportal.api;

import com.example.docsportal.client.Group21ConfigException;
import com.example.docsportal.client.Group21JobFailedException;
import com.example.docsportal.client.Group21RequestException;
import com.example.docsportal.drift.DriftAlertService;
import com.example.docsportal.drift.DriftRefreshService;
import com.example.docsportal.dto.DriftAlertDto;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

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

    @PostMapping("/{alertId}/update")
    public ResponseEntity<?> updateAlert(
            @PathVariable Long projectId,
            @PathVariable Long alertId
    ) throws TimeoutException {
        try {

            return ResponseEntity.ok(
                    driftRefreshService.refresh(
                            projectId, alertId
                    )
            );

        } catch (Group21ConfigException | Group21JobFailedException | Group21RequestException | TimeoutException ex) {
            throw ex;

        } catch (IllegalArgumentException ex) {

            return ResponseEntity.badRequest().body(
                    Map.of("error", ex.getMessage())
            );

        } catch (IllegalStateException ex) {

            return ResponseEntity.status(409).body(
                    Map.of("error", ex.getMessage())
            );

        } catch (InterruptedException ex) {

            Thread.currentThread().interrupt();

            return ResponseEntity.status(503).body(
                    Map.of("error", "Update interrupted")
            );

        } catch (Exception ex) {

            return ResponseEntity.status(500).body(
                    Map.of(
                            "error", "Document update failed",
                            "message", String.valueOf(
                                    ex.getMessage()
                            )
                    )
            );
        }
    }
}
