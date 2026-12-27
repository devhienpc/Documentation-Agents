package com.example.docsportal.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class QdrantVectorStoreTest {
    @Test
    void recreatesCollectionWithCosineDistanceWhenDimensionChanges() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        List<String> methods = new CopyOnWriteArrayList<>();
        AtomicReference<JsonNode> createBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/collections/docs_chunks", exchange -> {
            try (exchange) {
                String method = exchange.getRequestMethod();
                methods.add(method);
                if ("PUT".equals(method)) {
                    createBody.set(mapper.readTree(exchange.getRequestBody()));
                }
                byte[] body = ("GET".equals(method)
                        ? """
                        {"result":{"config":{"params":{"vectors":{"size":128,"distance":"Cosine"}}}}}
                        """
                        : "{\"result\":true}").getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            QdrantVectorStore store = new QdrantVectorStore(
                    mapper, "127.0.0.1", server.getAddress().getPort(), "docs_chunks");

            store.ensureCollection(768);

            assertThat(methods).containsExactly("GET", "DELETE", "PUT");
            assertThat(createBody.get().at("/vectors/size").asInt()).isEqualTo(768);
            assertThat(createBody.get().at("/vectors/distance").asText()).isEqualTo("Cosine");
        } finally {
            server.stop(0);
        }
    }
}
