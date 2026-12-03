package com.example.docsportal.api;

import com.example.docsportal.domain.ProjectQueryRepository;
import com.example.docsportal.dto.DocDetailResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/docs")
public class DocController {

    private final ProjectQueryRepository projectQueryRepository;
    private final ObjectMapper objectMapper;

    public DocController(ProjectQueryRepository projectQueryRepository, ObjectMapper objectMapper) {
        this.projectQueryRepository = projectQueryRepository;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/{docId}")
    public DocDetailResponse getDocById(@PathVariable("docId") long docId) {
        ProjectQueryRepository.DocDetailRow doc = projectQueryRepository.findDocById(docId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Document not found: " + docId
                ));

        List<DocDetailResponse.SpecItem> specs = projectQueryRepository.findSpecsByDocumentId(doc.id())
                .stream()
                .map(s -> new DocDetailResponse.SpecItem(s.id(), s.specKey(), s.specValue()))
                .toList();

        JsonNode parsedNodeIds = parseSourceNodeIds(doc.sourceNodeIdsJson());

        return new DocDetailResponse(
                doc.id(),
                doc.projectId(),
                doc.docId(),
                doc.title(),
                doc.path(),
                doc.markdown(),
                doc.mermaidDiagram(),
                parsedNodeIds,
                specs
        );
    }

    private JsonNode parseSourceNodeIds(String rawJson) {
        ArrayNode emptyArray = objectMapper.createArrayNode();
        if (rawJson == null || rawJson.isBlank()) {
            return emptyArray;
        }
        try {
            return objectMapper.readTree(rawJson);
        } catch (Exception ex) {
            return emptyArray;
        }
    }
}