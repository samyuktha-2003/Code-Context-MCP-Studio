package com.codecontext.model;

import java.time.Instant;

/**
 * Tracks the per-file incremental indexing state for change detection.
 */
public record IndexedFileRecord(
        String repoId,
        String filePath,
        String language,
        String sha256Hash,
        long lastModifiedEpochMs,
        long sizeBytes,
        String status,
        String errorMessage,
        int chunkCount,
        Instant indexedAt
) {
}
