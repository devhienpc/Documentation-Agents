
package com.example.docsportal.search;

import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Tách một {@link DocumentDto} thành danh sách {@link Chunk} dựa trên mảng
 * {@code specs}.
 * Không lập chỉ mục trường {@code markdown} và không so khớp cứng nội dung chữ
 * của {@code key}.
 */
@Component
public class Chunker {

    private static final Logger log = LoggerFactory.getLogger(Chunker.class);
    private static final Pattern LIST_ITEM_START = Pattern.compile("^\\s*(?:-\\s+|\\d+\\.\\s+).*");

    private final int maxChars;

    @Autowired
    public Chunker(@Value("${search.chunk.max-chars:3000}") int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("search.chunk.max-chars phải > 0");
        }
        this.maxChars = maxChars;
    }

    public int maxChars() {
        return maxChars;
    }

    /**
     * Tách các spec của tài liệu thành các chunk có độ dài không vượt quá
     * {@code maxChars}.
     */
    public List<Chunk> chunk(Long projectId, String commitSha, DocumentDto doc) {
        if (doc == null || doc.specs() == null || doc.specs().isEmpty()) {
            String docId = doc != null ? doc.docId() : "null";
            log.warn("Tài liệu '{}' không có specs hoặc specs rỗng, bỏ qua lập chỉ mục.", docId);
            return List.of();
        }

        List<String> sourceNodeIds = doc.sourceNodeIds() != null ? List.copyOf(doc.sourceNodeIds()) : List.of();
        List<Chunk> result = new ArrayList<>();

        List<SpecItem> specs = doc.specs();
        for (int position = 0; position < specs.size(); position++) {
            SpecItem spec = specs.get(position);
            String key = spec.key() != null ? spec.key() : "";
            String value = spec.value() != null ? spec.value() : "";
            String prefix = key + ": ";
            String fullText = prefix + value;

            if (fullText.length() <= maxChars) {
                result.add(buildChunk(projectId, commitSha, doc, key, position, 0, sourceNodeIds, fullText));
                continue;
            }

            List<String> parts = splitValue(prefix, value);
            for (int part = 0; part < parts.size(); part++) {
                result.add(buildChunk(projectId, commitSha, doc, key, position, part, sourceNodeIds, parts.get(part)));
            }
        }
        return result;
    }

    private Chunk buildChunk(
            Long projectId,
            String commitSha,
            DocumentDto doc,
            String specKey,
            int position,
            int part,
            List<String> sourceNodeIds,
            String text) {
        String chunkId = doc.docId() + "#" + position + "#" + part;
        String docPath = doc.path() != null ? doc.path() : "";
        return new Chunk(
                chunkId,
                projectId,
                commitSha,
                doc.docId(),
                doc.title(),
                docPath,
                specKey,
                position,
                part,
                sourceNodeIds,
                text,
                Chunk.computeContentHash(text));
    }

    private List<String> splitValue(String prefix, String value) {
        // Trường hợp hiếm: bản thân tiền tố đã dài >= ngưỡng, cắt cứng toàn văn bản
        if (prefix.length() >= maxChars) {
            return hardSplit(prefix + value, maxChars);
        }

        int bodyBudget = maxChars - prefix.length();
        List<String> items = groupLogicalItems(value);
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String item : items) {
            if (item.length() > bodyBudget) {
                if (!current.isEmpty()) {
                    chunks.add(prefix + current);
                    current.setLength(0);
                }
                for (String slice : hardSplit(item, bodyBudget)) {
                    chunks.add(prefix + slice);
                }
                continue;
            }

            if (current.isEmpty()) {
                current.append(item);
            } else if (current.length() + 1 + item.length() <= bodyBudget) {
                current.append('\n').append(item);
            } else {
                chunks.add(prefix + current);
                current.setLength(0);
                current.append(item);
            }
        }

        if (!current.isEmpty()) {
            chunks.add(prefix + current);
        }
        return chunks;
    }

    /**
     * Gom các dòng thuộc cùng một mục danh sách ("- " hoặc "1. ", "2. ") lại với
     * nhau.
     */
    private List<String> groupLogicalItems(String value) {
        String[] lines = value.split("\\r?\\n", -1);
        List<String> items = new ArrayList<>();
        StringBuilder currentItem = new StringBuilder();

        for (String line : lines) {
            if (LIST_ITEM_START.matcher(line).matches()) {
                if (!currentItem.isEmpty()) {
                    items.add(currentItem.toString());
                    currentItem.setLength(0);
                }
                currentItem.append(line);
            } else if (currentItem.isEmpty()) {
                currentItem.append(line);
            } else {
                // Nếu dòng trước không phải list item và dòng này cũng không phải, tách theo
                // dòng
                if (!LIST_ITEM_START.matcher(currentItem.toString()).matches()) {
                    items.add(currentItem.toString());
                    currentItem.setLength(0);
                    currentItem.append(line);
                } else {
                    currentItem.append('\n').append(line);
                }
            }
        }

        if (!currentItem.isEmpty()) {
            items.add(currentItem.toString());
        }
        return items;
    }

    private List<String> hardSplit(String text, int chunkSize) {
        List<String> parts = new ArrayList<>();
        for (int start = 0; start < text.length(); start += chunkSize) {
            int end = Math.min(start + chunkSize, text.length());
            parts.add(text.substring(start, end));
        }
        return parts;
    }
}
