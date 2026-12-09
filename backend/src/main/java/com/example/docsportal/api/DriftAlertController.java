package com.example.docsportal.api;

import com.example.docsportal.drift.DriftAlertService;
import com.example.docsportal.dto.DriftAlertDto;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/drift-alerts")
public class DriftAlertController {

    private final DriftAlertService driftAlertService;

    public DriftAlertController(DriftAlertService driftAlertService) {
        this.driftAlertService = driftAlertService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listAlerts(
            @PathVariable Long projectId,
            @RequestParam(required = false) String status
    ) {
        List<DriftAlertDto> alerts = driftAlertService.getAlertsByProject(projectId, status);
        return ResponseEntity.ok(Map.of(
                "projectId", projectId,
                "count", alerts.size(),
                "alerts", alerts
        ));
    }
}