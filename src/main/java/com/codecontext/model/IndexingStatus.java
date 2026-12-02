package com.codecontext.model;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Current visibility snapshot for an indexed repository.
 */
public record IndexingStatus(
        RepositoryInfo repository,
        Map<String, Integer> filesByLanguage,
        Map<String, Integer> chunksByType,
        int totalRelations,
        int totalKnowledgeNotes,
        int failedFilesCount,
        List<IndexedFileRecord> failedFiles,
        IndexingReport lastRun,
        String embeddingProvider,
        Instant checkedAt
) {
}
