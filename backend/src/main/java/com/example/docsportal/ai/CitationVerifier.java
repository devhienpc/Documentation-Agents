package com.example.docsportal.ai;

import com.example.docsportal.domain.SourceFileRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Kiểm chứng trích dẫn {@code file_path:start_line-end_line} dựa trên bảng {@code source_files}:
 * <ul>
 *     <li>file_path phải tồn tại ở đúng commit hiện tại của dự án;</li>
 *     <li>{@code 1 <= start_line <= end_line <= total_lines}.</li>
 * </ul>
 */
@Component
public class CitationVerifier {

    public record Result(ChatAgentService.Citation citation, boolean valid, String reason, int totalLines) {}

    public record Report(List<Result> results) {
        public List<Result> invalid() {
            return results.stream().filter(r -> !r.valid()).toList();
        }

        public List<ChatAgentService.Citation> validCitations() {
            return results.stream().filter(Result::valid).map(Result::citation).toList();
        }
    }

    private final SourceFileRepository sourceFileRepository;

    public CitationVerifier(SourceFileRepository sourceFileRepository) {
        this.sourceFileRepository = sourceFileRepository;
    }

    public Result verify(Long projectId, String commitSha, ChatAgentService.Citation c) {
        if (c == null || c.filePath() == null || c.filePath().isBlank()) {
            return new Result(c, false, "file_path rỗng", 0);
        }
        if (projectId == null || sourceFileRepository == null) {
            return new Result(c, false, "Không có ngữ cảnh dự án để kiểm chứng", 0);
        }
        String commit = commitSha;
        if (commit == null || commit.isBlank()) {
            commit = sourceFileRepository.findLatestCommitShaByProjectId(projectId).map(String::trim).orElse(null);
        }
        if (commit == null || commit.isBlank()) {
            return new Result(c, false, "Không xác định được commit hiện tại của dự án", 0);
        }
        String path = c.filePath().trim().replace('\\', '/');
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        var stored = sourceFileRepository.findFileContent(projectId, commit.trim(), path);
        if (stored.isEmpty()) {
            return new Result(c, false, "file_path '" + path + "' không tồn tại trong source_files ở commit " + commit, 0);
        }
        int total = stored.get().totalLines();
        if (total <= 0) {
            String content = stored.get().content() == null ? "" : stored.get().content();
            total = content.isEmpty() ? 0 : content.replace("\r\n", "\n").split("\n", -1).length;
        }
        if (c.startLine() < 1) {
            return new Result(c, false, "start_line phải >= 1 (file '" + path + "' có " + total + " dòng)", total);
        }
        if (c.endLine() < c.startLine()) {
            return new Result(c, false, "end_line (" + c.endLine() + ") nhỏ hơn start_line (" + c.startLine() + ")", total);
        }
        if (c.endLine() > total) {
            return new Result(c, false,
                    "end_line (" + c.endLine() + ") vượt quá tổng số dòng (" + total + ") của file '" + path + "'", total);
        }
        return new Result(c, true, null, total);
    }

    public Report verifyAll(Long projectId, String commitSha, List<ChatAgentService.Citation> citations) {
        List<Result> results = new ArrayList<>();
        if (citations != null) {
            for (ChatAgentService.Citation c : citations) {
                results.add(verify(projectId, commitSha, c));
            }
        }
        return new Report(results);
    }
}
