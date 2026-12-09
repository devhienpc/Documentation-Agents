package com.example.docsportal.api;

import com.example.docsportal.domain.SourceFileRepository;
import com.example.docsportal.dto.FileSliceResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api")
public class SourceFileController {

    private final SourceFileRepository sourceFileRepository;

    public SourceFileController(SourceFileRepository sourceFileRepository) {
        this.sourceFileRepository = sourceFileRepository;
    }

    @GetMapping("/files")
    public FileSliceResponse getFileSlice(
            @RequestParam(defaultValue = "1") long projectId,
            @RequestParam(required = false) String commitSha,
            @RequestParam String path,
            @RequestParam(defaultValue = "1") int start,
            @RequestParam(required = false) Integer end
    ) {
        String normalizedPath = normalizePath(path);
        if (normalizedPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path must not be blank");
        }

        String targetCommit = resolveTargetCommitSha(projectId, commitSha);

        SourceFileRepository.StoredSourceFile file = sourceFileRepository
                .findFileContent(projectId, targetCommit, normalizedPath)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "File not found: " + normalizedPath
                ));

        String rawContent = file.content() == null ? "" : file.content();
        String[] allLines = rawContent.split("\n", -1);
        int totalLines = file.totalLines() > 0 ? file.totalLines() : allLines.length;

        int safeStart = Math.max(1, start);
        int requestedEnd = (end == null) ? totalLines : end;
        int safeEnd = Math.min(totalLines, requestedEnd);

        List<FileSliceResponse.CodeLine> slice = new ArrayList<>();
        if (safeStart <= safeEnd && totalLines > 0) {
            for (int lineNum = safeStart; lineNum <= safeEnd; lineNum++) {
                String lineText = (lineNum - 1 < allLines.length) ? allLines[lineNum - 1] : "";
                slice.add(new FileSliceResponse.CodeLine(lineNum, lineText));
            }
        }

        return new FileSliceResponse(
                projectId,
                targetCommit,
                normalizedPath,
                totalLines,
                safeStart,
                safeEnd,
                slice
        );
    }

    private String resolveTargetCommitSha(long projectId, String commitSha) {
        if (commitSha != null && !commitSha.isBlank()) {
            return commitSha.trim();
        }
        return sourceFileRepository.findLatestCommitShaByProjectId(projectId)
                .filter(sha -> sha != null && !sha.isBlank())
                .map(String::trim)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "latest_commit_sha not found for projectId=" + projectId
                ));
    }

    private String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p;
    }
}