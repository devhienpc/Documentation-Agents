package com.example.docsportal.project;

import com.example.docsportal.dto.UserRecord;
import com.example.docsportal.domain.UserRole;
import com.example.docsportal.dto.LibraryProjectResponse;
import com.example.docsportal.domain.ProjectLibraryRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProjectLibraryService {

    private final ProjectLibraryRepository projectLibraryRepository;

    public ProjectLibraryService(ProjectLibraryRepository projectLibraryRepository) {
        this.projectLibraryRepository = projectLibraryRepository;
    }

    public List<LibraryProjectResponse> getLibraryProjects(UserRecord currentUser, String statusFilter) {
        if (currentUser == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Chưa đăng nhập");
        }

        boolean isPrivileged = currentUser.role() == UserRole.ADMIN || currentUser.role() == UserRole.DEV;
        if (!isPrivileged) {
            return projectLibraryRepository.findReadyProjects();
        }

        if (statusFilter != null && !statusFilter.isBlank()) {
            return projectLibraryRepository.findProjectsByStatus(statusFilter);
        }

        return projectLibraryRepository.findAllProjects();
    }

    @Transactional
    public void deleteProjectById(Long projectId) {
        if (!projectLibraryRepository.existsById(projectId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy project id=" + projectId);
        }
        projectLibraryRepository.deleteById(projectId);
    }
}