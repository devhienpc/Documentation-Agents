package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectQueryRepository projectQueryRepository;

    public ProjectController(ProjectQueryRepository projectQueryRepository) {
        this.projectQueryRepository = projectQueryRepository;
    }

    @GetMapping
    public List<ProjectQueryRepository.ProjectRow> getAllProjects() {
        return projectQueryRepository.findAllProjects();
    }
}