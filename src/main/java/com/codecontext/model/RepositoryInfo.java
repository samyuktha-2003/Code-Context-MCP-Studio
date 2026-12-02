package com.codecontext.model;

import java.time.Instant;
import java.util.List;

/**
 * Configured repository metadata and indexing summary.
 */
public record RepositoryInfo(
        String repoId,
        String name,
        String rootPath,
        List<String> ignorePatterns,
        String status,
        Instant lastIndexedAt,
        int totalFiles,
        int totalChunks
) {
}
