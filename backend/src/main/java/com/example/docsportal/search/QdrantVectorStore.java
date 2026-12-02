package com.example.docsportal.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bản cài đặt {@link VectorStore} giao tiếp với Qdrant qua REST API (độ đo Cosine).
 */
@Component
public class QdrantVectorStore implements VectorStore {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String collectionName;

    public QdrantVectorStore(
            ObjectMapper objectMapper,
            @Value("${qdrant.host:localhost}") String host,
            @Value("${qdrant.port:6333}") int port,
            @Value("${search.qdrant.collection:docs_chunks}") String collectionName
    ) {
        this.objectMapper = objectMapper;
        this.baseUrl = "http://" + host + ":" + port;
        this.collectionName = collectionName;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public void ensureCollection(int dimension) {
        try {
            HttpRequest checkReq = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/collections/" + collectionName))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> checkResp = httpClient.send(checkReq, HttpResponse.BodyHandlers.ofString());
            if (checkResp.statusCode() == 200) {
                return;
            }
            if (checkResp.statusCode() != 404) {
                throw new IllegalStateException("Kiểm tra Qdrant collection lỗi HTTP " + checkResp.statusCode() + ": " + checkResp.body());
            }

            String createBody = objectMapper.writeValueAsString(Map.of(
                    "vectors", Map.of(
                            "size", dimension,
                            "distance", "Cosine"
                    )
            ));
            HttpRequest createReq = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/collections/" + collectionName))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(createBody))
                    .build();
            HttpResponse<String> createResp = httpClient.send(createReq, HttpResponse.BodyHandlers.ofString());
            if (createResp.statusCode() < 200 || createResp.statusCode() >= 300) {
                throw new IllegalStateException("Tạo Qdrant collection lỗi HTTP " + createResp.statusCode() + ": " + createResp.body());
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Lỗi kết nối Qdrant khi ensureCollection", e);
        }
    }

    @Override
    public void upsert(List<ChunkVector> vectors) {
        if (vectors == null || vectors.isEmpty()) {
            return;
        }
        List<Map<String, Object>> points = new ArrayList<>(vectors.size());
        for (ChunkVector cv : vectors) {
            Chunk c = cv.chunk();
            String pointKey = c.projectId() + ":" + c.commitSha() + ":" + c.chunkId();
            String pointUuid = UUID.nameUUIDFromBytes(pointKey.getBytes(StandardCharsets.UTF_8)).toString();

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("chunk_id", c.chunkId());
            payload.put("project_id", c.projectId());
            payload.put("commit_sha", c.commitSha());
            payload.put("doc_id", c.docId());
            payload.put("doc_title", c.docTitle());
            payload.put("spec_key", c.specKey());
            payload.put("position", c.position());
            payload.put("part", c.part());
            payload.put("source_node_ids", c.sourceNodeIds());
            payload.put("text", c.text());

            points.add(Map.of(
                    "id", pointUuid,
                    "vector", toDoubleList(cv.vector()),
                    "payload", payload
            ));
        }

        sendJson("PUT", "/collections/" + collectionName + "/points?wait=true", Map.of("points", points));
    }

    @Override
    public void deleteByDoc(Long projectId, String commitSha, String docId) {
        if (projectId == null || commitSha == null || docId == null) {
            throw new IllegalArgumentException("projectId, commitSha và docId không được null khi deleteByDoc");
        }
        Map<String, Object> filter = buildMustFilter(new VectorFilter(projectId, commitSha, docId));
        sendJson("POST", "/collections/" + collectionName + "/points/delete?wait=true", Map.of("filter", filter));
    }

    @Override
    public List<VectorSearchHit> search(float[] queryVector, int k, VectorFilter filter) {
        if (filter == null || filter.projectId() == null || filter.commitSha() == null || filter.commitSha().isBlank()) {
            throw new IllegalArgumentException("VectorFilter bắt buộc phải có projectId và commitSha");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("vector", toDoubleList(queryVector));
        body.put("limit", k);
        body.put("with_payload", true);
        body.put("filter", buildMustFilter(filter));

        JsonNode root = sendJson("POST", "/collections/" + collectionName + "/points/search", body);
        JsonNode resultArray = root.path("result");
        if (!resultArray.isArray()) {
            return List.of();
        }

        List<VectorSearchHit> hits = new ArrayList<>(resultArray.size());
        for (JsonNode item : resultArray) {
            double score = item.path("score").asDouble();
            JsonNode payload = item.path("payload");
            List<String> sourceNodeIds = new ArrayList<>();
            JsonNode nodesArray = payload.path("source_node_ids");
            if (nodesArray.isArray()) {
                for (JsonNode n : nodesArray) {
                    sourceNodeIds.add(n.asText());
                }
            }
            Chunk chunk = new Chunk(
                    payload.path("chunk_id").asText(),
                    payload.path("project_id").asLong(),
                    payload.path("commit_sha").asText(),
                    payload.path("doc_id").asText(),
                    payload.path("doc_title").asText(),
                    payload.path("spec_key").asText(),
                    payload.path("position").asInt(),
                    payload.path("part").asInt(),
                    sourceNodeIds,
                    payload.path("text").asText()
            );
            hits.add(new VectorSearchHit(chunk, score));
        }
        return hits;
    }

    private Map<String, Object> buildMustFilter(VectorFilter filter) {
        List<Map<String, Object>> must = new ArrayList<>();
        must.add(matchCondition("project_id", filter.projectId()));
        must.add(matchCondition("commit_sha", filter.commitSha()));
        if (filter.docId() != null && !filter.docId().isBlank()) {
            must.add(matchCondition("doc_id", filter.docId()));
        }
        return Map.of("must", must);
    }

    private Map<String, Object> matchCondition(String key, Object value) {
        return Map.of("key", key, "match", Map.of("value", value));
    }

    private JsonNode sendJson(String method, String path, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json");
            if ("PUT".equals(method)) {
                builder.PUT(HttpRequest.BodyPublishers.ofString(json));
            } else {
                builder.POST(HttpRequest.BodyPublishers.ofString(json));
            }
            HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Qdrant API " + path + " lỗi HTTP " + response.statusCode() + ": " + response.body());
            }
            return objectMapper.readTree(response.body());
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Lỗi gọi Qdrant REST API: " + path, e);
        }
    }

    private List<Float> toDoubleList(float[] vector) {
        List<Float> list = new ArrayList<>(vector.length);
        for (float v : vector) {
            list.add(v);
        }
        return list;
    }
}
