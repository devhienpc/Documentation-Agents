package com.example.docsportal.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Bản cài đặt {@link VectorStore} giao tiếp với Qdrant qua REST API (độ đo Cosine).
 * Lưu {@code content_hash} (SHA-256) và {@code doc_path} trong payload để hỗ trợ lập chỉ mục tăng dần
 * và trả dữ liệu đầy đủ cho tầng Chat.
 */
@Component
public class QdrantVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(QdrantVectorStore.class);
    private static final int SCROLL_PAGE_SIZE = 256;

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

    public String collectionName() {
        return collectionName;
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
                JsonNode existingRoot = objectMapper.readTree(checkResp.body());
                int existingDim = existingRoot.path("result")
                        .path("config")
                        .path("params")
                        .path("vectors")
                        .path("size")
                        .asInt(-1);
                if (existingDim <= 0 || existingDim == dimension) {
                    return;
                }
                log.warn("Qdrant collection '{}' đang có số chiều {} khác với cấu hình mới ({}), tiến hành tạo lại collection.",
                        collectionName, existingDim, dimension);
                HttpRequest deleteReq = HttpRequest.newBuilder()
                        .uri(URI.create(baseUrl + "/collections/" + collectionName))
                        .timeout(Duration.ofSeconds(10))
                        .DELETE()
                        .build();
                httpClient.send(deleteReq, HttpResponse.BodyHandlers.ofString());
            } else if (checkResp.statusCode() != 404) {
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
            String pointUuid = toPointUuid(c.projectId(), c.commitSha(), c.chunkId());

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("chunk_id", c.chunkId());
            payload.put("project_id", c.projectId());
            payload.put("commit_sha", c.commitSha());
            payload.put("doc_id", c.docId());
            payload.put("doc_title", c.docTitle());
            payload.put("doc_path", c.docPath());
            payload.put("spec_key", c.specKey());
            payload.put("position", c.position());
            payload.put("part", c.part());
            payload.put("source_node_ids", c.sourceNodeIds());
            payload.put("text", c.text());
            payload.put("content_hash", c.contentHash());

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
    public void deleteByChunkIds(Long projectId, String commitSha, Collection<String> chunkIds) {
        if (projectId == null || commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException("projectId và commitSha không được để trống khi deleteByChunkIds");
        }
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        List<String> pointIds = chunkIds.stream()
                .map(cid -> toPointUuid(projectId, commitSha, cid))
                .toList();
        sendJson("POST", "/collections/" + collectionName + "/points/delete?wait=true", Map.of("points", pointIds));
    }

    @Override
    public List<Chunk> findAllChunks(Long projectId, String commitSha) {
        if (projectId == null || commitSha == null || commitSha.isBlank()) {
            throw new IllegalArgumentException("projectId và commitSha không được để trống khi findAllChunks");
        }
        Map<String, Object> filter = buildMustFilter(new VectorFilter(projectId, commitSha, null));
        List<Chunk> result = new ArrayList<>();
        JsonNode nextOffset = null;

        while (true) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("filter", filter);
            body.put("limit", SCROLL_PAGE_SIZE);
            body.put("with_payload", true);
            body.put("with_vector", false);
            if (nextOffset != null && !nextOffset.isNull() && !nextOffset.isMissingNode()) {
                body.put("offset", nextOffset);
            }

            JsonNode root = sendJsonAllowingNotFound("POST", "/collections/" + collectionName + "/points/scroll", body);
            if (root == null) {
                return List.of();
            }

            JsonNode resNode = root.path("result");
            JsonNode pointsArray = resNode.path("points");
            if (pointsArray.isArray()) {
                for (JsonNode pt : pointsArray) {
                    JsonNode payload = pt.path("payload");
                    if (payload.isObject()) {
                        result.add(parseChunkFromPayload(payload));
                    }
                }
            }

            nextOffset = resNode.get("next_page_offset");
            if (nextOffset == null || nextOffset.isNull() || nextOffset.isMissingNode()) {
                break;
            }
        }
        return result;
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

        JsonNode root = sendJsonAllowingNotFound("POST", "/collections/" + collectionName + "/points/search", body);
        if (root == null) {
            return List.of();
        }
        JsonNode resultArray = root.path("result");
        if (!resultArray.isArray()) {
            return List.of();
        }

        List<VectorSearchHit> hits = new ArrayList<>(resultArray.size());
        for (JsonNode item : resultArray) {
            double score = item.path("score").asDouble();
            JsonNode payload = item.path("payload");
            hits.add(new VectorSearchHit(parseChunkFromPayload(payload), score));
        }
        return hits;
    }

    private Chunk parseChunkFromPayload(JsonNode payload) {
        List<String> sourceNodeIds = new ArrayList<>();
        JsonNode nodesArray = payload.path("source_node_ids");
        if (nodesArray.isArray()) {
            for (JsonNode n : nodesArray) {
                sourceNodeIds.add(n.asText());
            }
        }
        String rawHash = payload.hasNonNull("content_hash") ? payload.path("content_hash").asText("") : "";
        return new Chunk(
                payload.path("chunk_id").asText(),
                payload.path("project_id").asLong(),
                payload.path("commit_sha").asText(),
                payload.path("doc_id").asText(),
                payload.path("doc_title").asText(),
                payload.path("doc_path").asText(""),
                payload.path("spec_key").asText(),
                payload.path("position").asInt(),
                payload.path("part").asInt(),
                sourceNodeIds,
                payload.path("text").asText(),
                rawHash
        );
    }

    private String toPointUuid(Long projectId, String commitSha, String chunkId) {
        String pointKey = projectId + ":" + commitSha + ":" + chunkId;
        return UUID.nameUUIDFromBytes(pointKey.getBytes(StandardCharsets.UTF_8)).toString();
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
        JsonNode res = sendHttp(method, path, payload, false);
        if (res == null) {
            throw new IllegalStateException("Qdrant collection chưa tồn tại khi gọi: " + path);
        }
        return res;
    }

    private JsonNode sendJsonAllowingNotFound(String method, String path, Object payload) {
        return sendHttp(method, path, payload, true);
    }

    private JsonNode sendHttp(String method, String path, Object payload, boolean allow404) {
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
            if (allow404 && response.statusCode() == 404) {
                return null;
            }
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
