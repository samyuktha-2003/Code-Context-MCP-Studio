package com.codecontext.web;

import com.codecontext.mcp.McpJsonRpcHandler;
import com.codecontext.mcp.McpToolRegistry;
import com.codecontext.model.CodeChunk;
import com.codecontext.model.IndexingReport;
import com.codecontext.model.IndexingStatus;
import com.codecontext.model.KnowledgeNote;
import com.codecontext.model.RepositoryInfo;
import com.codecontext.model.SearchMode;
import com.codecontext.model.SearchRequest;
import com.codecontext.model.SearchResult;
import com.codecontext.service.CodeContextEngine;
import com.codecontext.service.DependencyGraphService;
import com.codecontext.service.KnowledgeBaseService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * REST API for the React Developer Console and HTTP MCP JSON-RPC 2.0 endpoint (/mcp).
 */
@RestController
@CrossOrigin(origins = "*")
public class CodeContextController {

    private final CodeContextEngine engine;
    private final McpToolRegistry toolRegistry;
    private final McpJsonRpcHandler mcpHandler;

    public CodeContextController(CodeContextEngine engine,
                                 McpToolRegistry toolRegistry,
                                 McpJsonRpcHandler mcpHandler) {
        this.engine = engine;
        this.toolRegistry = toolRegistry;
        this.mcpHandler = mcpHandler;
    }

    // ---------- System & AI Model Info ----------

    @GetMapping("/api/ai-info")
    public Map<String, Object> aiInfo() {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("activeEmbeddingProvider", engine.embeddingProvider().name());
        info.put("embeddingDimension", engine.embeddingProvider().dimension());
        info.put("configuredMode", engine.config().embeddingConfig().providerType().name());
        info.put("supportedNeuralModels", List.of("ollama:nomic-embed-text", "ollama:mxbai-embed-large", "openai:text-embedding-3-small"));
        info.put("builtInModel", "code-semantic-local-v1 (384-dim zero-dependency semantic vectors + Lucene BM25 + RRF)");
        info.put("dataDirectory", engine.config().dataDirectory().toString());
        info.put("mcpEndpoint", "/mcp");
        info.put("mcpToolCount", toolRegistry.listTools().size());
        return info;
    }

    // ---------- Repository Management & Indexing ----------

    @GetMapping("/api/repositories")
    public List<RepositoryInfo> listRepositories() {
        return engine.indexingService().listRepositories();
    }

    public record IndexRepoPayload(String repoPath, String name, List<String> ignorePatterns, boolean forceReindex) {
    }

    @PostMapping("/api/repositories/index")
    public IndexingReport indexRepository(@RequestBody IndexRepoPayload payload) {
        if (payload == null || payload.repoPath() == null || payload.repoPath().isBlank()) {
            throw new IllegalArgumentException("Repository path ('repoPath') is required.");
        }
        return engine.indexingService().configureAndIndex(
                Path.of(payload.repoPath().trim()),
                payload.name(),
                payload.ignorePatterns() != null ? payload.ignorePatterns() : List.of(),
                payload.forceReindex()
        );
    }

    @PostMapping("/api/repositories/{repoId}/sync")
    public IndexingReport syncRepository(@PathVariable String repoId,
                                         @RequestParam(defaultValue = "false") boolean forceReindex) {
        return engine.indexingService().syncRepository(repoId, forceReindex);
    }

    @GetMapping("/api/repositories/{repoId}/status")
    public IndexingStatus getStatus(@PathVariable String repoId) {
        return engine.indexingService().getStatus(repoId);
    }

    // ---------- Hybrid / Semantic / Keyword Search & Source Retrieval ----------

    public record SearchPayload(String repoId, String query, String mode, String language, String chunkType, String pathPrefix, Integer topK) {
    }

    @PostMapping("/api/search")
    public Map<String, Object> search(@RequestBody SearchPayload payload) {
        if (payload == null || payload.query() == null || payload.query().isBlank()) {
            throw new IllegalArgumentException("Search query cannot be empty.");
        }
        SearchMode mode = (payload.mode() == null || payload.mode().isBlank())
                ? SearchMode.HYBRID
                : SearchMode.valueOf(payload.mode().trim().toUpperCase(Locale.ROOT));
        int topK = payload.topK() != null ? payload.topK() : 10;

        List<SearchResult> results = engine.searchService().search(new SearchRequest(
                payload.repoId(),
                payload.query(),
                mode,
                payload.language(),
                payload.chunkType(),
                payload.pathPrefix(),
                topK,
                true
        ));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", payload.query());
        out.put("mode", mode.name());
        out.put("embeddingProvider", engine.embeddingProvider().name());
        out.put("resultCount", results.size());
        out.put("results", results);
        return out;
    }

    @GetMapping("/api/chunks/{chunkId}")
    public CodeChunk getChunkSource(@PathVariable String chunkId) {
        return engine.searchService().getChunkSource(chunkId)
                .orElseThrow(() -> new IllegalArgumentException("Code chunk not found: " + chunkId));
    }

    // ---------- Dependency & Relationship Explorer ----------

    @GetMapping("/api/relations")
    public DependencyGraphService.RelatedCodeGraph exploreRelations(
            @RequestParam(required = false) String repoId,
            @RequestParam String target) {
        return engine.dependencyGraphService().explore(repoId, target);
    }

    // ---------- Reusable Codebase Knowledge Base ----------

    public record SaveNotePayload(
            String repoId, String noteId, String title, String category, String content,
            List<String> tags, List<String> relatedFiles, List<String> relatedSymbols) {
    }

    @GetMapping("/api/knowledge")
    public List<KnowledgeBaseService.ScoredKnowledgeNote> searchKnowledge(
            @RequestParam(required = false) String repoId,
            @RequestParam(required = false, defaultValue = "") String query,
            @RequestParam(required = false, defaultValue = "") String category,
            @RequestParam(defaultValue = "20") int topK) {
        return engine.knowledgeBaseService().searchNotes(repoId, query, category, topK);
    }

    @PostMapping("/api/knowledge")
    public KnowledgeNote saveKnowledge(@RequestBody SaveNotePayload payload) {
        return engine.knowledgeBaseService().saveNote(
                payload.repoId(),
                payload.noteId(),
                payload.title(),
                payload.category(),
                payload.content(),
                payload.tags(),
                payload.relatedFiles(),
                payload.relatedSymbols()
        );
    }

    public record RateNotePayload(boolean helpful, String refinedInsight) {
    }

    @PostMapping("/api/knowledge/{noteId}/rate")
    public KnowledgeNote rateKnowledge(@PathVariable String noteId, @RequestBody RateNotePayload payload) {
        return engine.knowledgeBaseService().rateNote(noteId, payload.helpful(), payload.refinedInsight());
    }

    // ---------- MCP Protocol HTTP Endpoint + Tool Discovery ----------

    @GetMapping("/api/mcp/tools")
    public Object listMcpTools() {
        return toolRegistry.listTools();
    }

    @PostMapping(value = "/mcp", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ObjectNode> handleMcpRpc(@RequestBody String rawJson) {
        Optional<ObjectNode> response = mcpHandler.handleMessage(rawJson);
        return response.map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.accepted().build());
    }
}
