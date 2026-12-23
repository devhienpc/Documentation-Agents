
package com.example.docsportal.search;

import com.example.docsportal.dto.CodeMapNode;
import com.example.docsportal.dto.DocumentDto;
import com.example.docsportal.dto.SpecItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private static final int MAX_CONTEXT_NODE_NAMES = 3;

    private final int maxChars;
    private final int minChars;
    private final boolean contextPrefixEnabled;
    private final boolean mergeSmallEnabled;
    private final boolean fallbackMarkdownEnabled;

    public Chunker(int maxChars) {
        this(maxChars, 400, false, false, false);
    }

    @Autowired
    public Chunker(
            @Value("${search.chunk.max-chars:3000}") int maxChars,
            @Value("${search.chunk.min-chars:400}") int minChars,
            @Value("${search.chunk.context-prefix:false}") boolean contextPrefixEnabled,
            @Value("${search.chunk.merge-small:false}") boolean mergeSmallEnabled,
            @Value("${search.chunk.fallback-markdown:false}") boolean fallbackMarkdownEnabled) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("search.chunk.max-chars phải > 0");
        }
        if (minChars < 0) {
            throw new IllegalArgumentException("search.chunk.min-chars phải >= 0");
        }
        this.maxChars = maxChars;
        this.minChars = minChars;
        this.contextPrefixEnabled = contextPrefixEnabled;
        this.mergeSmallEnabled = mergeSmallEnabled;
        this.fallbackMarkdownEnabled = fallbackMarkdownEnabled;
    }

    public int maxChars() {
        return maxChars;
    }

    public int minChars() {
        return minChars;
    }

    public boolean isContextPrefixEnabled() {
        return contextPrefixEnabled;
    }

    public boolean isMergeSmallEnabled() {
        return mergeSmallEnabled;
    }

    public boolean isFallbackMarkdownEnabled() {
        return fallbackMarkdownEnabled;
    }

    /**
     * Tách các spec của tài liệu thành các chunk có độ dài không vượt quá
     * {@code maxChars}.
     */
    public List<Chunk> chunk(Long projectId, String commitSha, DocumentDto doc) {
        return chunk(projectId, commitSha, doc, Map.of());
    }

    /**
     * Tách các spec (hoặc markdown dự phòng nếu bật cờ) kèm ngữ cảnh tên hàm/đường dẫn file
     * từ {@code code_map}.
     */
    public List<Chunk> chunk(
            Long projectId,
            String commitSha,
            DocumentDto doc,
            Map<String, CodeMapNode> nodeIndex) {
        if (doc == null) {
            log.warn("Tài liệu 'null' không hợp lệ, bỏ qua lập chỉ mục.");
            return List.of();
        }

        List<String> sourceNodeIds = doc.sourceNodeIds() != null ? List.copyOf(doc.sourceNodeIds()) : List.of();
        String contextHeader = contextPrefixEnabled ? buildContextHeader(doc, sourceNodeIds, nodeIndex) : "";

        // Trường hợp không có specs: chỉ lập chỉ mục markdown khi bật fallback-markdown
        if (doc.specs() == null || doc.specs().isEmpty()) {
            if (!fallbackMarkdownEnabled) {
                log.warn("Tài liệu '{}' không có specs hoặc specs rỗng, bỏ qua lập chỉ mục.", doc.docId());
                return List.of();
            }
            String md = doc.markdown() != null ? doc.markdown().trim() : "";
            if (md.isEmpty()) {
                log.warn("Tài liệu '{}' không có specs và markdown rỗng, bỏ qua lập chỉ mục.", doc.docId());
                return List.of();
            }
            return chunkMarkdownFallback(projectId, commitSha, doc, sourceNodeIds, contextHeader, md);
        }

        List<SpecItem> specs = doc.specs();

        // Trường hợp gộp specs ngắn thành 1 chunk duy nhất khi bật merge-small
        if (mergeSmallEnabled && specs.size() > 1) {
            StringBuilder mergedBody = new StringBuilder();
            List<String> keys = new ArrayList<>(specs.size());
            for (int i = 0; i < specs.size(); i++) {
                SpecItem spec = specs.get(i);
                String key = spec.key() != null ? spec.key() : "";
                String value = spec.value() != null ? spec.value() : "";
                if (!key.isBlank()) {
                    keys.add(key);
                }
                if (i > 0) {
                    mergedBody.append('\n');
                }
                mergedBody.append(key).append(": ").append(value);
            }
            if (mergedBody.length() < minChars) {
                String fullText = contextHeader.isEmpty()
                        ? mergedBody.toString()
                        : contextHeader + "\n" + mergedBody;
                if (fullText.length() <= maxChars) {
                    String mergedKey = keys.isEmpty() ? "merged" : String.join(", ", keys);
                    String docPath = doc.path() != null ? doc.path() : "";
                    String chunkId = doc.docId() + "#merged#0";
                    return List.of(new Chunk(
                            chunkId,
                            projectId,
                            commitSha,
                            doc.docId(),
                            doc.title(),
                            docPath,
                            mergedKey,
                            0,
                            0,
                            sourceNodeIds,
                            fullText,
                            Chunk.computeContentHash(fullText)));
                }
            }
        }

        List<Chunk> result = new ArrayList<>();
        for (int position = 0; position < specs.size(); position++) {
            SpecItem spec = specs.get(position);
            String key = spec.key() != null ? spec.key() : "";
            String value = spec.value() != null ? spec.value() : "";
            String prefix = contextHeader.isEmpty()
                    ? key + ": "
                    : contextHeader + "\n" + key + ": ";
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

    private List<Chunk> chunkMarkdownFallback(
            Long projectId,
            String commitSha,
            DocumentDto doc,
            List<String> sourceNodeIds,
            String contextHeader,
            String markdown) {
        String prefix = contextHeader.isEmpty() ? "" : contextHeader + "\n";
        String fullText = prefix + markdown;
        String docPath = doc.path() != null ? doc.path() : "";
        List<Chunk> result = new ArrayList<>();

        if (fullText.length() <= maxChars) {
            result.add(new Chunk(
                    doc.docId() + "#md#0",
                    projectId,
                    commitSha,
                    doc.docId(),
                    doc.title(),
                    docPath,
                    "markdown",
                    0,
                    0,
                    sourceNodeIds,
                    fullText,
                    Chunk.computeContentHash(fullText)));
            return result;
        }

        List<String> parts = splitValue(prefix, markdown);
        for (int part = 0; part < parts.size(); part++) {
            String text = parts.get(part);
            result.add(new Chunk(
                    doc.docId() + "#md#" + part,
                    projectId,
                    commitSha,
                    doc.docId(),
                    doc.title(),
                    docPath,
                    "markdown",
                    0,
                    part,
                    sourceNodeIds,
                    text,
                    Chunk.computeContentHash(text)));
        }
        return result;
    }

    private String buildContextHeader(
            DocumentDto doc,
            List<String> sourceNodeIds,
            Map<String, CodeMapNode> nodeIndex) {
        String title = doc.title() != null ? doc.title().trim() : "";
        String filePath = "";
        Set<String> fnNames = new LinkedHashSet<>();

        if (nodeIndex != null && !nodeIndex.isEmpty() && sourceNodeIds != null) {
            for (String nodeId : sourceNodeIds) {
                CodeMapNode node = nodeIndex.get(nodeId);
                if (node == null) {
                    continue;
                }
                if (filePath.isEmpty() && node.filePath() != null && !node.filePath().isBlank()) {
                    filePath = node.filePath().trim();
                }
                if (node.name() != null && !node.name().isBlank() && fnNames.size() < MAX_CONTEXT_NODE_NAMES) {
                    fnNames.add(node.name().trim());
                }
            }
        }
        if (filePath.isEmpty() && doc.path() != null && !doc.path().isBlank()) {
            filePath = doc.path().trim();
        }

        List<String> parts = new ArrayList<>(3);
        if (!title.isEmpty()) {
            parts.add(title);
        }
        if (!filePath.isEmpty()) {
            parts.add(filePath);
        }
        if (!fnNames.isEmpty()) {
            parts.add(String.join(", ", fnNames));
        }
        return String.join(" | ", parts);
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
