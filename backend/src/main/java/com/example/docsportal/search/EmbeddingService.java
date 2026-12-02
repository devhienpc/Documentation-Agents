package com.example.docsportal.search;

import java.util.List;

/**
 * Dịch vụ chuyển đổi văn bản thành vector embedding.
 */
public interface EmbeddingService {

    /**
     * Tạo vector embedding cho một đoạn văn bản.
     */
    float[] embed(String text);

    /**
     * Tạo vector embedding theo lô cho danh sách văn bản.
     */
    List<float[]> embedBatch(List<String> texts);

    /**
     * Số chiều của vector embedding đầu ra.
     */
    int dimension();
}
