package com.example.docsportal.code;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app.code-sync")
public record CodeSyncProperties(
        long maxFileSizeBytes,
        int binaryProbeBytes,
        List<String> ignoredDirs
) {
    public CodeSyncProperties {
        if (maxFileSizeBytes <= 0) {
            maxFileSizeBytes = 524_288L; // 512 KB
        }
        if (binaryProbeBytes <= 0) {
            binaryProbeBytes = 8_192;    // 8 KB
        }
        if (ignoredDirs == null || ignoredDirs.isEmpty()) {
            ignoredDirs = List.of(".git", "node_modules", "target", "build", "dist", ".next", "cache");
        }
    }
}