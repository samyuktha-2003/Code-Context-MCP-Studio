package com.codecontext.service;

import com.codecontext.embedding.EmbeddingProvider;
import com.codecontext.embedding.LocalSemanticEmbeddingProvider;
import com.codecontext.embedding.VectorMath;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.SearchMode;
import com.codecontext.model.SearchRequest;
import com.codecontext.model.SearchResult;
import com.codecontext.storage.ContextStore;
import com.codecontext.storage.LuceneKeywordIndex;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Executes semantic, keyword (Lucene BM25), and hybrid (RRF + weighted fusion) code searches,
 * and retrieves full source code for selected chunks or file ranges.
 */
public class SearchService {

    private static final int RRF_K = 60;

    private final ContextStore store;
    private final LuceneKeywordIndex luceneIndex;
    private final EmbeddingProvider embeddingProvider;
    private final IndexingService indexingService;

    public SearchService(ContextStore store,
                         LuceneKeywordIndex luceneIndex,
                         EmbeddingProvider embeddingProvider,
                         IndexingService indexingService) {
        this.store = store;
        this.luceneIndex = luceneIndex;
        this.embeddingProvider = embeddingProvider;
        this.indexingService = indexingService;
    }

    public List<SearchResult> search(SearchRequest request) {
        if (request.query() == null || request.query().isBlank()) {
            throw new IllegalArgumentException("Search query cannot be empty.");
        }

        String repoId = indexingService.resolveRepository(request.repoId())
                .orElseThrow(() -> new IllegalArgumentException(
                        "No indexed repository found. Run configure_and_index_repository first."))
                .repoId();

        List<CodeChunk> candidateChunks = store.findChunksByRepo(
                repoId, request.languageFilter(), request.chunkTypeFilter(), request.pathPrefix());
        if (candidateChunks.isEmpty()) {
            return List.of();
        }

        Map<String, CodeChunk> chunkById = new HashMap<>(candidateChunks.size());
        for (CodeChunk chunk : candidateChunks) {
            chunkById.put(chunk.id(), chunk);
        }

        Map<String, Double> semanticScores = new HashMap<>();
        List<String> semanticRanking = List.of();
        if (request.mode() == SearchMode.SEMANTIC || request.mode() == SearchMode.HYBRID) {
            float[] queryVector = embeddingProvider.embed(request.query());
            List<Map.Entry<String, Double>> scored = new ArrayList<>(candidateChunks.size());
            for (CodeChunk chunk : candidateChunks) {
                double sim = Math.max(0.0, VectorMath.cosineSimilarity(queryVector, chunk.embedding()));
                semanticScores.put(chunk.id(), sim);
                scored.add(Map.entry(chunk.id(), sim));
            }
            scored.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
            semanticRanking = scored.stream().map(Map.Entry::getKey).toList();
        }

        Map<String, Double> keywordScores = new HashMap<>();
        List<String> keywordRanking = List.of();
        if (request.mode() == SearchMode.KEYWORD || request.mode() == SearchMode.HYBRID) {
            List<LuceneKeywordIndex.KeywordHit> hits = luceneIndex.search(
                    repoId,
                    request.query(),
                    request.languageFilter(),
                    request.chunkTypeFilter(),
                    request.pathPrefix(),
                    Math.max(request.topK() * 5, 50)
            );
            double maxBm25 = hits.stream().mapToDouble(LuceneKeywordIndex.KeywordHit::bm25Score).max().orElse(1.0);
            if (maxBm25 <= 0.0) {
                maxBm25 = 1.0;
            }
            List<String> kRank = new ArrayList<>(hits.size());
            for (LuceneKeywordIndex.KeywordHit hit : hits) {
                if (chunkById.containsKey(hit.chunkId())) {
                    keywordScores.put(hit.chunkId(), hit.bm25Score() / maxBm25);
                    kRank.add(hit.chunkId());
                }
            }
            keywordRanking = kRank;
        }

        Map<String, Integer> semanticRankPos = indexPositions(semanticRanking);
        Map<String, Integer> keywordRankPos = indexPositions(keywordRanking);

        List<String> queryTokens = LocalSemanticEmbeddingProvider.tokenizeCodeAndProse(request.query());
        String normalizedQuery = request.query().trim().toLowerCase(Locale.ROOT);

        List<SearchResult> results = new ArrayList<>();
        for (CodeChunk chunk : candidateChunks) {
            double sem = semanticScores.getOrDefault(chunk.id(), 0.0);
            double kw = keywordScores.getOrDefault(chunk.id(), 0.0);

            if (request.mode() == SearchMode.KEYWORD && kw <= 0.0) {
                continue;
            }

            double symbolBoost = computeSymbolBoost(chunk, normalizedQuery, queryTokens);
            double combined;
            String reason;

            switch (request.mode()) {
                case SEMANTIC -> {
                    combined = sem + (symbolBoost * 0.15);
                    reason = String.format(Locale.ROOT, "semantic=%.3f", sem);
                }
                case KEYWORD -> {
                    combined = kw + (symbolBoost * 0.25);
                    reason = String.format(Locale.ROOT, "keyword=%.3f", kw);
                }
                case HYBRID -> {
                    double rrf = 0.0;
                    if (semanticRankPos.containsKey(chunk.id())) {
                        rrf += 1.0 / (RRF_K + semanticRankPos.get(chunk.id()) + 1);
                    }
                    if (keywordRankPos.containsKey(chunk.id())) {
                        rrf += 1.0 / (RRF_K + keywordRankPos.get(chunk.id()) + 1);
                    }
                    // Normalized blend combining dense semantic meaning, BM25 keyword precision, RRF rank consensus, and exact symbol match
                    combined = (0.45 * sem) + (0.35 * kw) + (12.0 * rrf) + (0.20 * symbolBoost);
                    reason = String.format(Locale.ROOT, "hybrid(semantic=%.3f, keyword=%.3f, rrf=%.4f)", sem, kw, rrf);
                }
                default -> {
                    combined = sem;
                    reason = "semantic";
                }
            }

            if (combined <= 0.01) {
                continue;
            }

            String preview = request.includeSourcePreview() ? buildPreview(chunk.sourceCode(), 18) : "";
            Map<String, String> meta = new LinkedHashMap<>(chunk.metadata());
            if (!chunk.modifiers().isEmpty()) {
                meta.put("modifiers", String.join(" ", chunk.modifiers()));
            }
            if (!chunk.imports().isEmpty()) {
                meta.put("importCount", String.valueOf(chunk.imports().size()));
            }

            results.add(new SearchResult(
                    chunk.id(),
                    chunk.repoId(),
                    chunk.filePath(),
                    chunk.language(),
                    chunk.chunkType(),
                    chunk.symbolName(),
                    chunk.qualifiedName(),
                    chunk.parentSymbol(),
                    chunk.startLine(),
                    chunk.endLine(),
                    chunk.signature(),
                    chunk.docstring(),
                    chunk.annotations(),
                    round4(combined),
                    round4(sem),
                    round4(kw),
                    reason,
                    preview,
                    meta
            ));
        }

        results.sort(Comparator.comparingDouble(SearchResult::combinedScore).reversed());
        if (results.size() > request.topK()) {
            return results.subList(0, request.topK());
        }
        return results;
    }

    public Optional<CodeChunk> getChunkSource(String chunkId) {
        return store.findChunkById(chunkId);
    }

    public List<CodeChunk> getFileChunks(String repoIdOrPath, String filePath) {
        String repoId = indexingService.resolveRepository(repoIdOrPath)
                .orElseThrow(() -> new IllegalArgumentException("Repository not found: " + repoIdOrPath))
                .repoId();
        return store.findChunksByFile(repoId, filePath);
    }

    private static Map<String, Integer> indexPositions(List<String> ids) {
        Map<String, Integer> map = new HashMap<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            map.put(ids.get(i), i);
        }
        return map;
    }

    private static double computeSymbolBoost(CodeChunk chunk, String normalizedQuery, List<String> queryTokens) {
        String sym = chunk.symbolName().toLowerCase(Locale.ROOT);
        String qual = chunk.qualifiedName().toLowerCase(Locale.ROOT);
        if (sym.equals(normalizedQuery) || qual.equals(normalizedQuery)) {
            return 1.0;
        }
        if (normalizedQuery.contains(sym) && sym.length() >= 3) {
            return 0.7;
        }
        long matched = queryTokens.stream().filter(t -> sym.contains(t) || qual.contains(t)).count();
        if (queryTokens.isEmpty()) {
            return 0.0;
        }
        return Math.min(0.6, (double) matched / queryTokens.size());
    }

    private static String buildPreview(String source, int maxLines) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        String[] lines = source.split("\\R", -1);
        if (lines.length <= maxLines) {
            return source;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxLines; i++) {
            sb.append(lines[i]).append('\n');
        }
        sb.append("... (").append(lines.length - maxLines).append(" more lines; call get_code_chunk_source for full code)");
        return sb.toString();
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }
}
