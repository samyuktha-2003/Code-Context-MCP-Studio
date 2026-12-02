package com.codecontext.model;

import java.util.List;
import java.util.Map;

/**
 * Ranked search result containing location, metadata, score breakdown, and optional preview.
 */
public record SearchResult(
        String chunkId,
        String repoId,
        String filePath,
        String language,
        ChunkType chunkType,
        String symbolName,
        String qualifiedName,
        String parentSymbol,
        int startLine,
        int endLine,
        String signature,
        String docstring,
        List<String> annotations,
        double combinedScore,
        double semanticScore,
        double keywordScore,
        String matchReason,
        String sourcePreview,
        Map<String, String> metadata
) {
}
