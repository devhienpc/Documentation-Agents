package com.example.docsportal.drift;

/**
 * Nội dung diff dạng unified của một tệp mã nguồn.
 */
public record FileDiff(
        String filePath,
        String patch,
        boolean truncated
) {
}
