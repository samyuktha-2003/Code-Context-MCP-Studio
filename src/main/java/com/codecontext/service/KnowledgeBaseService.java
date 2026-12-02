package com.codecontext.service;

import com.codecontext.embedding.EmbeddingProvider;
import com.codecontext.embedding.LocalSemanticEmbeddingProvider;
import com.codecontext.embedding.VectorMath;
import com.codecontext.model.KnowledgeNote;
import com.codecontext.storage.ContextStore;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Persists, retrieves, and refines reusable architectural/contextual knowledge notes about a codebase,
 * allowing code context quality to improve across AI coding sessions.
 */
public class KnowledgeBaseService {

    public record ScoredKnowledgeNote(
            KnowledgeNote note,
            double relevanceScore
    ) {
    }

    private final ContextStore store;
    private final EmbeddingProvider embeddingProvider;
    private final IndexingService indexingService;

    public KnowledgeBaseService(ContextStore store,
                                EmbeddingProvider embeddingProvider,
                                IndexingService indexingService) {
        this.store = store;
        this.embeddingProvider = embeddingProvider;
        this.indexingService = indexingService;
    }

    public KnowledgeNote saveNote(String repoIdOrPath,
                                  String noteId,
                                  String title,
                                  String category,
                                  String content,
                                  List<String> tags,
                                  List<String> relatedFiles,
                                  List<String> relatedSymbols) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Knowledge note title cannot be empty.");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Knowledge note content cannot be empty.");
        }

        String repoId = indexingService.resolveRepository(repoIdOrPath)
                .orElseThrow(() -> new IllegalArgumentException("Repository not found: " + repoIdOrPath))
                .repoId();

        Instant now = Instant.now();
        if (noteId != null && !noteId.isBlank()) {
            KnowledgeNote existing = store.findKnowledgeNoteById(noteId.trim())
                    .orElseThrow(() -> new IllegalArgumentException("Knowledge note not found: " + noteId));
            KnowledgeNote updated = new KnowledgeNote(
                    existing.id(),
                    existing.repoId(),
                    title.trim(),
                    normalizeCategory(category),
                    content.trim(),
                    mergeUnique(existing.tags(), tags),
                    mergeUnique(existing.relatedFiles(), relatedFiles),
                    mergeUnique(existing.relatedSymbols(), relatedSymbols),
                    Math.min(2.0, existing.confidenceScore() + 0.05),
                    existing.usageCount(),
                    existing.helpfulVotes(),
                    existing.createdAt(),
                    now
            );
            store.saveKnowledgeNote(updated);
            return updated;
        }

        KnowledgeNote note = new KnowledgeNote(
                "note-" + UUID.randomUUID().toString().substring(0, 10),
                repoId,
                title.trim(),
                normalizeCategory(category),
                content.trim(),
                tags != null ? tags : List.of(),
                relatedFiles != null ? relatedFiles : List.of(),
                relatedSymbols != null ? relatedSymbols : List.of(),
                1.0,
                0,
                0,
                now,
                now
        );
        store.saveKnowledgeNote(note);
        return note;
    }

    public List<ScoredKnowledgeNote> searchNotes(String repoIdOrPath, String query, String categoryFilter, int topK) {
        String repoId = indexingService.resolveRepository(repoIdOrPath)
                .orElseThrow(() -> new IllegalArgumentException("Repository not found: " + repoIdOrPath))
                .repoId();

        List<KnowledgeNote> notes = store.listKnowledgeNotes(repoId);
        if (notes.isEmpty()) {
            return List.of();
        }

        String normalizedCat = categoryFilter == null ? "" : categoryFilter.trim().toLowerCase(Locale.ROOT);
        boolean hasQuery = query != null && !query.isBlank();
        float[] queryVec = hasQuery ? embeddingProvider.embed(query) : null;
        List<String> queryTokens = hasQuery ? LocalSemanticEmbeddingProvider.tokenizeCodeAndProse(query) : List.of();

        List<ScoredKnowledgeNote> scored = new ArrayList<>();
        for (KnowledgeNote note : notes) {
            if (!normalizedCat.isEmpty() && !note.category().toLowerCase(Locale.ROOT).equals(normalizedCat)) {
                continue;
            }
            double score;
            if (!hasQuery) {
                score = note.confidenceScore() + (note.helpfulVotes() * 0.05);
            } else {
                String fullText = note.title() + " " + note.category() + " " + note.content() + " "
                        + String.join(" ", note.tags()) + " " + String.join(" ", note.relatedSymbols())
                        + " " + String.join(" ", note.relatedFiles());
                float[] noteVec = embeddingProvider.embed(fullText);
                double sem = Math.max(0.0, VectorMath.cosineSimilarity(queryVec, noteVec));

                String lowerText = fullText.toLowerCase(Locale.ROOT);
                long tokenHits = queryTokens.stream().filter(lowerText::contains).count();
                double kw = queryTokens.isEmpty() ? 0.0 : (double) tokenHits / queryTokens.size();

                // Boost proven, high-confidence notes so knowledge quality improves over time
                double qualityMultiplier = Math.max(0.4, Math.min(1.5, note.confidenceScore() + (note.helpfulVotes() * 0.05)));
                score = ((0.55 * sem) + (0.45 * kw)) * qualityMultiplier;
            }
            if (!hasQuery || score > 0.05) {
                scored.add(new ScoredKnowledgeNote(note, Math.round(score * 10000.0) / 10000.0));
            }
        }

        scored.sort(Comparator.comparingDouble(ScoredKnowledgeNote::relevanceScore).reversed());
        int limit = topK <= 0 ? 10 : topK;
        List<ScoredKnowledgeNote> top = scored.size() > limit ? scored.subList(0, limit) : scored;

        // Track retrieval usage on returned notes
        List<ScoredKnowledgeNote> result = new ArrayList<>(top.size());
        for (ScoredKnowledgeNote item : top) {
            KnowledgeNote n = item.note();
            KnowledgeNote bumped = new KnowledgeNote(
                    n.id(), n.repoId(), n.title(), n.category(), n.content(),
                    n.tags(), n.relatedFiles(), n.relatedSymbols(),
                    n.confidenceScore(), n.usageCount() + 1, n.helpfulVotes(),
                    n.createdAt(), n.updatedAt()
            );
            store.saveKnowledgeNote(bumped);
            result.add(new ScoredKnowledgeNote(bumped, item.relevanceScore()));
        }
        return result;
    }

    public KnowledgeNote rateNote(String noteId, boolean helpful, String refinedInsight) {
        KnowledgeNote existing = store.findKnowledgeNoteById(noteId)
                .orElseThrow(() -> new IllegalArgumentException("Knowledge note not found: " + noteId));

        double delta = helpful ? 0.15 : -0.20;
        double nextConfidence = Math.max(0.1, Math.min(2.0, existing.confidenceScore() + delta));
        int nextVotes = existing.helpfulVotes() + (helpful ? 1 : -1);
        String nextContent = (refinedInsight != null && !refinedInsight.isBlank())
                ? existing.content() + "\n\n[Refinement]: " + refinedInsight.trim()
                : existing.content();

        KnowledgeNote updated = new KnowledgeNote(
                existing.id(),
                existing.repoId(),
                existing.title(),
                existing.category(),
                nextContent,
                existing.tags(),
                existing.relatedFiles(),
                existing.relatedSymbols(),
                Math.round(nextConfidence * 100.0) / 100.0,
                existing.usageCount(),
                nextVotes,
                existing.createdAt(),
                Instant.now()
        );
        store.saveKnowledgeNote(updated);
        return updated;
    }

    private static String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return "architecture";
        }
        return category.trim().toLowerCase(Locale.ROOT);
    }

    private static List<String> mergeUnique(List<String> first, List<String> second) {
        Set<String> set = new LinkedHashSet<>();
        if (first != null) {
            set.addAll(first);
        }
        if (second != null) {
            set.addAll(second);
        }
        return new ArrayList<>(set);
    }
}
