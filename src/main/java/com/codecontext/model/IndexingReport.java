package com.codecontext.model;

import java.time.Instant;
import java.util.List;

/**
 * Detailed outcome of an indexing or incremental synchronization run.
 */
public record IndexingReport(
        String runId,
        String repoId,
        String rootPath,
        String status,
        int filesScanned,
        int filesIndexed,
        int filesSkippedUnchanged,
        int filesDeleted,
        int filesUnsupported,
        int filesFailed,
        int chunksCreated,
        int relationsCreated,
        long durationMs,
        Instant completedAt,
        List<FileFailure> failures,
        List<String> warnings
) {
    public record FileFailure(String filePath, String reason) {
    }
}
