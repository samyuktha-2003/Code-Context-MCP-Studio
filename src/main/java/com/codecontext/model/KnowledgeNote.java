package com.codecontext.model;

import java.time.Instant;
import java.util.List;

/**
 * Reusable knowledge note captured about a codebase so AI assistants avoid rediscovering context.
 */
public record KnowledgeNote(
        String id,
        String repoId,
        String title,
        String category,
        String content,
        List<String> tags,
        List<String> relatedFiles,
        List<String> relatedSymbols,
        double confidenceScore,
        int usageCount,
        int helpfulVotes,
        Instant createdAt,
        Instant updatedAt
) {
}
