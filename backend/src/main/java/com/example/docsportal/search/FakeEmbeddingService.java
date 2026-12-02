package com.example.docsportal.search;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Bản cài đặt giả {@link EmbeddingService} tạo vector xác định từ hash của văn bản (không gọi mạng).
 * Dùng cho unit test và chạy thử cục bộ khi chưa cấu hình mô hình embedding thật.
 */
@Service
@ConditionalOnProperty(name = "embedding.provider", havingValue = "fake", matchIfMissing = true)
public class FakeEmbeddingService implements EmbeddingService {

    private final int dimension;

    @Autowired
    public FakeEmbeddingService(@Value("${embedding.dimension:128}") int dimension) {
        if (dimension <= 0) {
            throw new IllegalArgumentException("embedding.dimension phải > 0");
        }
        this.dimension = dimension;
    }

    @Override
    public float[] embed(String text) {
        String normalized = text == null ? "" : text.toLowerCase(Locale.ROOT).trim();
        float[] vec = new float[dimension];

        // Băm toàn văn bản để đảm bảo mọi chuỗi khác nhau đều có thành phần xác định
        accumulateHash(vec, "__full__:" + normalized, 1.0f);

        // Băm từng token (feature hashing) để giữ độ tương đồng cơ bản khi test cục bộ
        String[] tokens = normalized.split("[\\s\\p{Punct}]+");
        for (String token : tokens) {
            if (!token.isEmpty()) {
                accumulateHash(vec, token, 1.0f);
            }
        }

        normalize(vec);
        return vec;
    }

    @Override
    public List<float[]> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<float[]> result = new ArrayList<>(texts.size());
        for (String text : texts) {
            result.add(embed(text));
        }
        return result;
    }

    @Override
    public int dimension() {
        return dimension;
    }

    private void accumulateHash(float[] vec, String input, float weight) {
        byte[] digest = sha256(input);
        ByteBuffer buffer = ByteBuffer.wrap(digest);
        int idx = Math.floorMod(buffer.getInt(), dimension);
        float sign = (buffer.getInt() & 1) == 0 ? 1.0f : -1.0f;
        vec[idx] += sign * weight;
    }

    private static byte[] sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return md.digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 không khả dụng", e);
        }
    }

    private static void normalize(float[] vec) {
        double sumSq = 0.0;
        for (float v : vec) {
            sumSq += (double) v * v;
        }
        if (sumSq == 0.0) {
            vec[0] = 1.0f;
            return;
        }
        float norm = (float) Math.sqrt(sumSq);
        for (int i = 0; i < vec.length; i++) {
            vec[i] /= norm;
        }
    }
}
