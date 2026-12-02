package com.codecontext.model;

/**
 * Parameters for querying indexed source code.
 */
public record SearchRequest(
        String repoId,
        String query,
        SearchMode mode,
        String languageFilter,
        String chunkTypeFilter,
        String pathPrefix,
        int topK,
        boolean includeSourcePreview
) {
    public SearchRequest {
        if (mode == null) {
            mode = SearchMode.HYBRID;
        }
        if (topK <= 0) {
            topK = 10;
        }
    }
}
