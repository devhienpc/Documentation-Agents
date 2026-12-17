package com.example.docsportal.api;

import com.example.docsportal.dto.UserRecord;
import com.example.docsportal.dto.LibraryProjectResponse;
import com.example.docsportal.project.ProjectLibraryService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
public class ProjectLibraryController {

    private final ProjectLibraryService projectLibraryService;

    public ProjectLibraryController(ProjectLibraryService projectLibraryService) {
        this.projectLibraryService = projectLibraryService;
    }

    // Lấy danh sách thư viện project theo vai trò
    @GetMapping("/library")
    public List<LibraryProjectResponse> getLibrary(
            @AuthenticationPrincipal UserRecord currentUser,
            @RequestParam(value = "status", required = false) String status
    ) {
        return projectLibraryService.getLibraryProjects(currentUser, status);
    }

    // Xóa project theo ID
    @DeleteMapping("/projects/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void deleteProject(@PathVariable("id") Long id) {
        projectLibraryService.deleteProjectById(id);
    }
}