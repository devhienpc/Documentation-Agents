package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftAlertRepository;
import com.example.docsportal.dto.DriftAlertDto;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DriftAlertService {

    private final DriftAlertRepository driftAlertRepository;

    public DriftAlertService(DriftAlertRepository driftAlertRepository) {
        this.driftAlertRepository = driftAlertRepository;
    }

    public List<DriftAlertDto> getAlertsByProject(Long projectId, String status) {
        return driftAlertRepository.findByProjectId(projectId, status);
    }
}