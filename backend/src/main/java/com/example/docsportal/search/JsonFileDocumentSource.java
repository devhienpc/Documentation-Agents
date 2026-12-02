package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.JobResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Bản cài đặt {@link DocumentSource} đọc trực tiếp từ file JSON mẫu (mặc định mock-2.1/result_1.json).
 */
@Component
@ConditionalOnProperty(name = "search.source", havingValue = "json", matchIfMissing = true)
public class JsonFileDocumentSource implements DocumentSource {

    private final ObjectMapper objectMapper;
    private final String sampleJsonPath;

    public JsonFileDocumentSource(
            ObjectMapper objectMapper,
            @Value("${search.sample-json:mock-2.1/result_1.json}") String sampleJsonPath
    ) {
        this.objectMapper = objectMapper;
        this.sampleJsonPath = sampleJsonPath;
    }

    @Override
    public List<DocumentDto> loadDocuments(Long projectId, String commitSha) {
        JobResult result = readJobResult();
        return result.documents() != null ? result.documents() : List.of();
    }

    @Override
    public List<CodeMapNode> loadNodes(Long projectId, String commitSha) {
        JobResult result = readJobResult();
        return result.codeMap() != null ? result.codeMap() : List.of();
    }

    private JobResult readJobResult() {
        Path resolved = resolvePath(sampleJsonPath);
        try {
            return objectMapper.readValue(resolved.toFile(), JobResult.class);
        } catch (IOException e) {
            throw new IllegalStateException("Không thể đọc file JSON mẫu tại: " + resolved.toAbsolutePath(), e);
        }
    }

    /**
     * Hỗ trợ chạy từ thư mục gốc repo hoặc từ thư mục con backend/.
     */
    private Path resolvePath(String configuredPath) {
        Path direct = Path.of(configuredPath);
        if (Files.exists(direct)) {
            return direct;
        }
        Path parentRelative = Path.of("..").resolve(configuredPath).normalize();
        if (Files.exists(parentRelative)) {
            return parentRelative;
        }
        return direct;
    }
}
