package com.codecontext.service;

import com.codecontext.model.CodeChunk;
import com.codecontext.model.CodeRelation;
import com.codecontext.storage.ContextStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Explores structural relationships and dependencies between code chunks (callers, callees,
 * inheritance, implementations, imports, and type usages).
 */
public class DependencyGraphService {

    public record RelatedCodeGraph(
            CodeChunk focusChunk,
            List<RelationSummary> outgoingRelations,
            List<RelationSummary> incomingRelations,
            List<CodeChunkSummary> resolvedRelatedChunks,
            List<CodeChunkSummary> siblingChunksInSameFile
    ) {
    }

    public record RelationSummary(
            String relationType,
            String sourceSymbol,
            String sourceFilePath,
            String targetSymbol,
            int lineNumber,
            String resolvedTargetChunkId
    ) {
    }

    public record CodeChunkSummary(
            String chunkId,
            String symbolName,
            String qualifiedName,
            String chunkType,
            String filePath,
            int startLine,
            int endLine,
            String signature
    ) {
        public static CodeChunkSummary from(CodeChunk c) {
            return new CodeChunkSummary(
                    c.id(), c.symbolName(), c.qualifiedName(), c.chunkType().name(),
                    c.filePath(), c.startLine(), c.endLine(), c.signature()
            );
        }
    }

    private final ContextStore store;
    private final IndexingService indexingService;

    public DependencyGraphService(ContextStore store, IndexingService indexingService) {
        this.store = store;
        this.indexingService = indexingService;
    }

    public RelatedCodeGraph explore(String repoIdOrPath, String chunkIdOrSymbol) {
        if (chunkIdOrSymbol == null || chunkIdOrSymbol.isBlank()) {
            throw new IllegalArgumentException("chunkId or symbolName is required.");
        }

        CodeChunk focus = resolveFocusChunk(repoIdOrPath, chunkIdOrSymbol.trim())
                .orElseThrow(() -> new IllegalArgumentException(
                        "No indexed code chunk found for identifier/symbol: '" + chunkIdOrSymbol + "'"));

        String repoId = focus.repoId();
        Map<String, CodeChunkSummary> relatedMap = new LinkedHashMap<>();

        List<CodeRelation> rawOutgoing = store.findOutgoingRelations(repoId, focus.id());
        List<RelationSummary> outgoing = new ArrayList<>();
        for (CodeRelation rel : rawOutgoing) {
            String targetName = simplifyTargetSymbol(rel.targetSymbol());
            List<CodeChunk> resolved = store.findChunksBySymbol(repoId, targetName);
            String targetChunkId = resolved.isEmpty() ? null : resolved.get(0).id();
            for (CodeChunk targetChunk : resolved) {
                if (!targetChunk.id().equals(focus.id())) {
                    relatedMap.putIfAbsent(targetChunk.id(), CodeChunkSummary.from(targetChunk));
                }
            }
            outgoing.add(new RelationSummary(
                    rel.relationType().name(),
                    rel.sourceSymbol(),
                    rel.sourceFilePath(),
                    rel.targetSymbol(),
                    rel.lineNumber(),
                    targetChunkId
            ));
        }

        List<CodeRelation> rawIncoming = store.findIncomingRelations(repoId, focus.symbolName(), focus.qualifiedName());
        List<RelationSummary> incoming = new ArrayList<>();
        Set<String> seenIncoming = new LinkedHashSet<>();
        for (CodeRelation rel : rawIncoming) {
            if (rel.sourceChunkId().equals(focus.id())) {
                continue;
            }
            String dedupKey = rel.sourceChunkId() + "|" + rel.relationType() + "|" + rel.lineNumber();
            if (!seenIncoming.add(dedupKey)) {
                continue;
            }
            store.findChunkById(rel.sourceChunkId()).ifPresent(src -> relatedMap.putIfAbsent(src.id(), CodeChunkSummary.from(src)));
            incoming.add(new RelationSummary(
                    rel.relationType().name(),
                    rel.sourceSymbol(),
                    rel.sourceFilePath(),
                    rel.targetSymbol(),
                    rel.lineNumber(),
                    focus.id()
            ));
        }

        List<CodeChunkSummary> siblings = store.findChunksByFile(repoId, focus.filePath()).stream()
                .filter(c -> !c.id().equals(focus.id()))
                .map(CodeChunkSummary::from)
                .toList();

        return new RelatedCodeGraph(
                focus,
                outgoing,
                incoming,
                new ArrayList<>(relatedMap.values()),
                siblings
        );
    }

    private Optional<CodeChunk> resolveFocusChunk(String repoIdOrPath, String chunkIdOrSymbol) {
        Optional<CodeChunk> byId = store.findChunkById(chunkIdOrSymbol);
        if (byId.isPresent()) {
            return byId;
        }
        String repoId = indexingService.resolveRepository(repoIdOrPath)
                .orElseThrow(() -> new IllegalArgumentException("Repository not found: " + repoIdOrPath))
                .repoId();
        List<CodeChunk> bySymbol = store.findChunksBySymbol(repoId, chunkIdOrSymbol);
        return bySymbol.isEmpty() ? Optional.empty() : Optional.of(bySymbol.get(0));
    }

    private static String simplifyTargetSymbol(String rawTarget) {
        if (rawTarget == null) {
            return "";
        }
        int dot = rawTarget.lastIndexOf('.');
        return (dot >= 0 && dot + 1 < rawTarget.length()) ? rawTarget.substring(dot + 1) : rawTarget;
    }
}
