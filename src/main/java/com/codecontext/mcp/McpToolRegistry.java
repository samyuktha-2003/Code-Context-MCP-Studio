package com.codecontext.mcp;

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
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Defines all MCP tools, resources, and prompts and executes them against CodeContextEngine.
 */
public class McpToolRegistry {

    private final CodeContextEngine engine;
    private final ObjectMapper mapper;

    public McpToolRegistry(CodeContextEngine engine, ObjectMapper mapper) {
        this.engine = engine;
        this.mapper = mapper;
    }

    public ArrayNode listTools() {
        ArrayNode tools = mapper.createArrayNode();

        tools.add(toolDef(
                "configure_and_index_repository",
                "Configure a local source-code repository and index its AST structure, metadata, vector embeddings, and dependency relations.",
                schema(
                        Map.of(
                                "repoPath", prop("string", "Absolute path to the local source-code repository"),
                                "name", prop("string", "Optional human-readable repository name"),
                                "ignorePatterns", arrayProp("Optional glob patterns to ignore (in addition to .gitignore)"),
                                "forceReindex", prop("boolean", "Re-index all files even if unchanged (default false)")
                        ),
                        List.of("repoPath")
                )
        ));

        tools.add(toolDef(
                "sync_repository",
                "Detect modified, added, and deleted files in an indexed repository and synchronize only changed files.",
                schema(
                        Map.of(
                                "repoId", prop("string", "Repository ID or root path (optional if only one repository is configured)"),
                                "forceReindex", prop("boolean", "Force full re-index regardless of SHA-256 hash")
                        ),
                        List.of()
                )
        ));

        tools.add(toolDef(
                "get_indexing_status",
                "Inspect indexing visibility: file counts by language, chunk types, dependency relations, failed files, and embedding model info.",
                schema(
                        Map.of("repoId", prop("string", "Repository ID or root path (optional)")),
                        List.of()
                )
        ));

        tools.add(toolDef(
                "list_repositories",
                "List all configured and indexed repositories stored in the Code Context knowledge base.",
                schema(Map.of(), List.of())
        ));

        tools.add(toolDef(
                "search_code",
                "Search indexed codebase using HYBRID (semantic + BM25 keyword + RRF), SEMANTIC, or KEYWORD mode.",
                schema(
                        Map.of(
                                "query", prop("string", "Natural-language question, symbol name, or keyword query"),
                                "repoId", prop("string", "Optional repository ID or root path"),
                                "mode", enumProp("Search mode: HYBRID (default), SEMANTIC, or KEYWORD", List.of("HYBRID", "SEMANTIC", "KEYWORD")),
                                "language", prop("string", "Optional language filter (e.g. java, python, typescript, go)"),
                                "chunkType", prop("string", "Optional structural type filter (CLASS, METHOD, FUNCTION, INTERFACE, etc.)"),
                                "pathPrefix", prop("string", "Optional relative path prefix filter (e.g. src/main/java)"),
                                "topK", prop("integer", "Maximum number of results to return (default 10)")
                        ),
                        List.of("query")
                )
        ));

        tools.add(toolDef(
                "get_code_chunk_source",
                "Retrieve the complete source code and full structural metadata for a selected chunkId or filePath.",
                schema(
                        Map.of(
                                "chunkId", prop("string", "Unique chunkId returned by search_code"),
                                "repoId", prop("string", "Repository ID (used when querying by filePath)"),
                                "filePath", prop("string", "Relative file path to retrieve all chunks for that file")
                        ),
                        List.of()
                )
        ));

        tools.add(toolDef(
                "explore_related_code",
                "Explore structural relationships (outgoing calls, extends, implements, imports, type usages and incoming callers) for a chunkId or symbol.",
                schema(
                        Map.of(
                                "target", prop("string", "chunkId or symbol name (e.g. AuthService or AuthService#login(2))"),
                                "repoId", prop("string", "Optional repository ID or root path")
                        ),
                        List.of("target")
                )
        ));

        tools.add(toolDef(
                "save_knowledge_note",
                "Save or update a reusable note about architecture, conventions, pitfalls, or discovered insights for future AI sessions.",
                schema(
                        Map.of(
                                "repoId", prop("string", "Optional repository ID or root path"),
                                "noteId", prop("string", "Optional existing noteId to update/refine"),
                                "title", prop("string", "Short descriptive title of the insight"),
                                "category", prop("string", "Category such as architecture, auth, database, bugfix, convention"),
                                "content", prop("string", "Detailed reusable explanation or context"),
                                "tags", arrayProp("Searchable tags"),
                                "relatedFiles", arrayProp("Related relative file paths"),
                                "relatedSymbols", arrayProp("Related class/method/function names")
                        ),
                        List.of("title", "content")
                )
        ));

        tools.add(toolDef(
                "search_knowledge_notes",
                "Retrieve previously saved reusable knowledge notes ranked by relevance, confidence, and helpfulness.",
                schema(
                        Map.of(
                                "query", prop("string", "Topic, question, or symbol to search stored knowledge"),
                                "repoId", prop("string", "Optional repository ID or root path"),
                                "category", prop("string", "Optional category filter"),
                                "topK", prop("integer", "Maximum notes to return (default 5)")
                        ),
                        List.of()
                )
        ));

        tools.add(toolDef(
                "rate_knowledge_note",
                "Provide feedback on a retrieved knowledge note (helpful/unhelpful + optional refinement) so context improves over time.",
                schema(
                        Map.of(
                                "noteId", prop("string", "ID of the knowledge note"),
                                "helpful", prop("boolean", "true if the note was accurate/useful, false if outdated/misleading"),
                                "refinedInsight", prop("string", "Optional additional context or correction to append")
                        ),
                        List.of("noteId", "helpful")
                )
        ));

        return tools;
    }

    public ObjectNode callTool(String name, JsonNode args) {
        JsonNode safeArgs = (args == null || args.isNull()) ? mapper.createObjectNode() : args;
        try {
            Object payload = switch (name) {
                case "configure_and_index_repository" -> handleConfigureAndIndex(safeArgs);
                case "sync_repository" -> handleSync(safeArgs);
                case "get_indexing_status" -> handleStatus(safeArgs);
                case "list_repositories" -> engine.indexingService().listRepositories();
                case "search_code" -> handleSearch(safeArgs);
                case "get_code_chunk_source" -> handleGetSource(safeArgs);
                case "explore_related_code" -> handleExploreRelated(safeArgs);
                case "save_knowledge_note" -> handleSaveNote(safeArgs);
                case "search_knowledge_notes" -> handleSearchNotes(safeArgs);
                case "rate_knowledge_note" -> handleRateNote(safeArgs);
                default -> throw new IllegalArgumentException("Unknown MCP tool: " + name);
            };
            return successResult(payload);
        } catch (Exception e) {
            return errorResult(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    public ArrayNode listResources() {
        ArrayNode resources = mapper.createArrayNode();
        for (RepositoryInfo repo : engine.indexingService().listRepositories()) {
            ObjectNode statusRes = mapper.createObjectNode();
            statusRes.put("uri", "codecontext://repo/" + repo.repoId() + "/status");
            statusRes.put("name", repo.name() + " Indexing Status");
            statusRes.put("description", "Current indexing status and language breakdown for " + repo.rootPath());
            statusRes.put("mimeType", "application/json");
            resources.add(statusRes);

            ObjectNode notesRes = mapper.createObjectNode();
            notesRes.put("uri", "codecontext://repo/" + repo.repoId() + "/knowledge");
            notesRes.put("name", repo.name() + " Reusable Knowledge");
            notesRes.put("description", "Saved architectural and contextual notes for " + repo.name());
            notesRes.put("mimeType", "application/json");
            resources.add(notesRes);
        }
        return resources;
    }

    public ObjectNode readResource(String uri) throws Exception {
        if (uri == null || !uri.startsWith("codecontext://repo/")) {
            throw new IllegalArgumentException("Unsupported resource URI: " + uri);
        }
        String rest = uri.substring("codecontext://repo/".length());
        String[] parts = rest.split("/", 2);
        if (parts.length < 2) {
            throw new IllegalArgumentException("Invalid resource URI: " + uri);
        }
        String repoId = parts[0];
        String kind = parts[1];
        Object content = switch (kind) {
            case "status" -> engine.indexingService().getStatus(repoId);
            case "knowledge" -> engine.knowledgeBaseService().searchNotes(repoId, "", "", 50);
            default -> throw new IllegalArgumentException("Unknown resource kind: " + kind);
        };

        ObjectNode item = mapper.createObjectNode();
        item.put("uri", uri);
        item.put("mimeType", "application/json");
        item.put("text", mapper.writerWithDefaultPrettyPrinter().writeValueAsString(content));

        ObjectNode result = mapper.createObjectNode();
        result.set("contents", mapper.createArrayNode().add(item));
        return result;
    }

    public ArrayNode listPrompts() {
        ArrayNode prompts = mapper.createArrayNode();
        ObjectNode p = mapper.createObjectNode();
        p.put("name", "onboard_codebase");
        p.put("description", "Guide an AI assistant to inspect repository status, retrieve prior knowledge notes, and search entry points.");
        prompts.add(p);
        return prompts;
    }

    public ObjectNode getPrompt(String name) {
        if (!"onboard_codebase".equals(name)) {
            throw new IllegalArgumentException("Unknown prompt: " + name);
        }
        ObjectNode msg = mapper.createObjectNode();
        msg.put("role", "user");
        ObjectNode content = mapper.createObjectNode();
        content.put("type", "text");
        content.put("text", "First call `get_indexing_status` and `search_knowledge_notes` to recall existing project context, "
                + "then use `search_code` (HYBRID mode) and `explore_related_code` before editing files.");
        msg.set("content", content);

        ObjectNode result = mapper.createObjectNode();
        result.put("description", "Efficient codebase onboarding workflow");
        result.set("messages", mapper.createArrayNode().add(msg));
        return result;
    }

    private IndexingReport handleConfigureAndIndex(JsonNode args) {
        String repoPath = requiredText(args, "repoPath");
        String name = optText(args, "name");
        List<String> ignores = readStringList(args.get("ignorePatterns"));
        boolean force = args.has("forceReindex") && args.get("forceReindex").asBoolean(false);
        return engine.indexingService().configureAndIndex(Path.of(repoPath), name, ignores, force);
    }

    private IndexingReport handleSync(JsonNode args) {
        String repoId = optText(args, "repoId");
        boolean force = args.has("forceReindex") && args.get("forceReindex").asBoolean(false);
        return engine.indexingService().syncRepository(repoId, force);
    }

    private IndexingStatus handleStatus(JsonNode args) {
        return engine.indexingService().getStatus(optText(args, "repoId"));
    }

    private Map<String, Object> handleSearch(JsonNode args) {
        String query = requiredText(args, "query");
        String repoId = optText(args, "repoId");
        String rawMode = optText(args, "mode");
        SearchMode mode = rawMode.isBlank() ? SearchMode.HYBRID : SearchMode.valueOf(rawMode.trim().toUpperCase(Locale.ROOT));
        String language = optText(args, "language");
        String chunkType = optText(args, "chunkType");
        String pathPrefix = optText(args, "pathPrefix");
        int topK = args.has("topK") ? args.get("topK").asInt(10) : 10;

        List<SearchResult> results = engine.searchService().search(
                new SearchRequest(repoId, query, mode, language, chunkType, pathPrefix, topK, true));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("query", query);
        out.put("mode", mode.name());
        out.put("embeddingProvider", engine.embeddingProvider().name());
        out.put("resultCount", results.size());
        out.put("results", results);
        return out;
    }

    private Object handleGetSource(JsonNode args) {
        String chunkId = optText(args, "chunkId");
        if (!chunkId.isBlank()) {
            CodeChunk chunk = engine.searchService().getChunkSource(chunkId)
                    .orElseThrow(() -> new IllegalArgumentException("Code chunk not found: " + chunkId));
            return chunkWithoutEmbedding(chunk);
        }
        String filePath = optText(args, "filePath");
        if (!filePath.isBlank()) {
            String repoId = optText(args, "repoId");
            List<CodeChunk> chunks = engine.searchService().getFileChunks(repoId, filePath);
            if (chunks.isEmpty()) {
                throw new IllegalArgumentException("No indexed chunks found for filePath: " + filePath);
            }
            return chunks.stream().map(this::chunkWithoutEmbedding).toList();
        }
        throw new IllegalArgumentException("Provide either 'chunkId' or 'filePath'.");
    }

    private Map<String, Object> handleExploreRelated(JsonNode args) {
        String target = requiredText(args, "target");
        String repoId = optText(args, "repoId");
        DependencyGraphService.RelatedCodeGraph graph = engine.dependencyGraphService().explore(repoId, target);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("focusChunk", chunkWithoutEmbedding(graph.focusChunk()));
        out.put("outgoingRelations", graph.outgoingRelations());
        out.put("incomingRelations", graph.incomingRelations());
        out.put("resolvedRelatedChunks", graph.resolvedRelatedChunks());
        out.put("siblingChunksInSameFile", graph.siblingChunksInSameFile());
        return out;
    }

    private KnowledgeNote handleSaveNote(JsonNode args) {
        return engine.knowledgeBaseService().saveNote(
                optText(args, "repoId"),
                optText(args, "noteId"),
                requiredText(args, "title"),
                optText(args, "category"),
                requiredText(args, "content"),
                readStringList(args.get("tags")),
                readStringList(args.get("relatedFiles")),
                readStringList(args.get("relatedSymbols"))
        );
    }

    private List<KnowledgeBaseService.ScoredKnowledgeNote> handleSearchNotes(JsonNode args) {
        return engine.knowledgeBaseService().searchNotes(
                optText(args, "repoId"),
                optText(args, "query"),
                optText(args, "category"),
                args.has("topK") ? args.get("topK").asInt(5) : 5
        );
    }

    private KnowledgeNote handleRateNote(JsonNode args) {
        String noteId = requiredText(args, "noteId");
        if (!args.has("helpful")) {
            throw new IllegalArgumentException("Missing required boolean parameter 'helpful'");
        }
        boolean helpful = args.get("helpful").asBoolean();
        String refinement = optText(args, "refinedInsight");
        return engine.knowledgeBaseService().rateNote(noteId, helpful, refinement);
    }

    private Map<String, Object> chunkWithoutEmbedding(CodeChunk c) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", c.id());
        map.put("repoId", c.repoId());
        map.put("filePath", c.filePath());
        map.put("language", c.language());
        map.put("chunkType", c.chunkType());
        map.put("symbolName", c.symbolName());
        map.put("qualifiedName", c.qualifiedName());
        map.put("parentSymbol", c.parentSymbol());
        map.put("startLine", c.startLine());
        map.put("endLine", c.endLine());
        map.put("signature", c.signature());
        map.put("docstring", c.docstring());
        map.put("annotations", c.annotations());
        map.put("modifiers", c.modifiers());
        map.put("imports", c.imports());
        map.put("metadata", c.metadata());
        map.put("sourceCode", c.sourceCode());
        return map;
    }

    private ObjectNode successResult(Object payload) throws Exception {
        ObjectNode textContent = mapper.createObjectNode();
        textContent.put("type", "text");
        textContent.put("text", mapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload));

        ObjectNode result = mapper.createObjectNode();
        result.set("content", mapper.createArrayNode().add(textContent));
        result.set("structuredContent", mapper.valueToTree(payload));
        result.put("isError", false);
        return result;
    }

    private ObjectNode errorResult(String message) {
        ObjectNode textContent = mapper.createObjectNode();
        textContent.put("type", "text");
        textContent.put("text", "ERROR: " + message);

        ObjectNode result = mapper.createObjectNode();
        result.set("content", mapper.createArrayNode().add(textContent));
        result.put("isError", true);
        return result;
    }

    private ObjectNode toolDef(String name, String description, ObjectNode inputSchema) {
        ObjectNode node = mapper.createObjectNode();
        node.put("name", name);
        node.put("description", description);
        node.set("inputSchema", inputSchema);
        return node;
    }

    private ObjectNode schema(Map<String, ObjectNode> properties, List<String> required) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode propsNode = mapper.createObjectNode();
        properties.forEach(propsNode::set);
        schema.set("properties", propsNode);
        if (!required.isEmpty()) {
            ArrayNode req = mapper.createArrayNode();
            required.forEach(req::add);
            schema.set("required", req);
        }
        return schema;
    }

    private ObjectNode prop(String type, String description) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", type);
        node.put("description", description);
        return node;
    }

    private ObjectNode enumProp(String description, List<String> values) {
        ObjectNode node = prop("string", description);
        ArrayNode arr = mapper.createArrayNode();
        values.forEach(arr::add);
        node.set("enum", arr);
        return node;
    }

    private ObjectNode arrayProp(String description) {
        ObjectNode node = mapper.createObjectNode();
        node.put("type", "array");
        node.put("description", description);
        ObjectNode items = mapper.createObjectNode();
        items.put("type", "string");
        node.set("items", items);
        return node;
    }

    private static String requiredText(JsonNode node, String field) {
        if (!node.hasNonNull(field) || node.get(field).asText().isBlank()) {
            throw new IllegalArgumentException("Missing required parameter '" + field + "'");
        }
        return node.get(field).asText().trim();
    }

    private static String optText(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText().trim() : "";
    }

    private static List<String> readStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        node.forEach(el -> {
            String s = el.asText("").trim();
            if (!s.isEmpty()) {
                list.add(s);
            }
        });
        return list;
    }
}
