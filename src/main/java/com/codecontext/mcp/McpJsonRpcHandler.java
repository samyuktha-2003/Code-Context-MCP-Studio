package com.codecontext.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Optional;

/**
 * Protocol-compliant MCP JSON-RPC 2.0 dispatcher usable across both STDIO and HTTP transports.
 */
public class McpJsonRpcHandler {

    private static final String PROTOCOL_VERSION = "2024-11-05";

    private final McpToolRegistry toolRegistry;
    private final ObjectMapper mapper;

    public McpJsonRpcHandler(McpToolRegistry toolRegistry, ObjectMapper mapper) {
        this.toolRegistry = toolRegistry;
        this.mapper = mapper;
    }

    /**
     * Handles a single JSON-RPC 2.0 request or notification.
     * Notifications (requests without an id) return Optional.empty().
     */
    public Optional<ObjectNode> handleMessage(String rawJson) {
        JsonNode req;
        try {
            req = mapper.readTree(rawJson);
        } catch (Exception e) {
            return Optional.of(errorResponse(null, -32700, "Parse error: " + e.getMessage()));
        }

        if (!req.isObject()) {
            return Optional.of(errorResponse(null, -32600, "Invalid JSON-RPC Request"));
        }

        JsonNode idNode = req.get("id");
        boolean isNotification = (idNode == null || idNode.isNull())
                && req.has("method")
                && req.get("method").asText().startsWith("notifications/");

        String method = req.hasNonNull("method") ? req.get("method").asText() : "";
        JsonNode params = req.has("params") ? req.get("params") : mapper.createObjectNode();

        if (isNotification || idNode == null) {
            // MCP notifications like notifications/initialized do not produce a response
            return Optional.empty();
        }

        try {
            ObjectNode result = switch (method) {
                case "initialize" -> handleInitialize();
                case "ping" -> mapper.createObjectNode();
                case "tools/list" -> {
                    ObjectNode res = mapper.createObjectNode();
                    res.set("tools", toolRegistry.listTools());
                    yield res;
                }
                case "tools/call" -> {
                    String toolName = params.hasNonNull("name") ? params.get("name").asText() : "";
                    JsonNode arguments = params.get("arguments");
                    yield toolRegistry.callTool(toolName, arguments);
                }
                case "resources/list" -> {
                    ObjectNode res = mapper.createObjectNode();
                    res.set("resources", toolRegistry.listResources());
                    yield res;
                }
                case "resources/read" -> {
                    String uri = params.hasNonNull("uri") ? params.get("uri").asText() : "";
                    yield toolRegistry.readResource(uri);
                }
                case "prompts/list" -> {
                    ObjectNode res = mapper.createObjectNode();
                    res.set("prompts", toolRegistry.listPrompts());
                    yield res;
                }
                case "prompts/get" -> {
                    String promptName = params.hasNonNull("name") ? params.get("name").asText() : "";
                    yield toolRegistry.getPrompt(promptName);
                }
                default -> throw new MethodNotFoundException("Method not found: " + method);
            };
            return Optional.of(successResponse(idNode, result));
        } catch (MethodNotFoundException e) {
            return Optional.of(errorResponse(idNode, -32601, e.getMessage()));
        } catch (IllegalArgumentException e) {
            return Optional.of(errorResponse(idNode, -32602, e.getMessage()));
        } catch (Exception e) {
            return Optional.of(errorResponse(idNode, -32603, e.getMessage() != null ? e.getMessage() : "Internal error"));
        }
    }

    private ObjectNode handleInitialize() {
        ObjectNode serverInfo = mapper.createObjectNode();
        serverInfo.put("name", "code-context-mcp-server");
        serverInfo.put("version", "1.0.0");

        ObjectNode capabilities = mapper.createObjectNode();
        capabilities.set("tools", mapper.createObjectNode().put("listChanged", false));
        capabilities.set("resources", mapper.createObjectNode().put("subscribe", false).put("listChanged", false));
        capabilities.set("prompts", mapper.createObjectNode().put("listChanged", false));

        ObjectNode result = mapper.createObjectNode();
        result.put("protocolVersion", PROTOCOL_VERSION);
        result.set("capabilities", capabilities);
        result.set("serverInfo", serverInfo);
        result.put("instructions",
                "Use configure_and_index_repository to index a local repo, search_code (HYBRID mode) to find relevant code, "
                        + "get_code_chunk_source for complete source, explore_related_code for dependencies, "
                        + "and save_knowledge_note / search_knowledge_notes to preserve context across sessions.");
        return result;
    }

    private ObjectNode successResponse(JsonNode idNode, ObjectNode result) {
        ObjectNode res = mapper.createObjectNode();
        res.put("jsonrpc", "2.0");
        res.set("id", idNode);
        res.set("result", result);
        return res;
    }

    private ObjectNode errorResponse(JsonNode idNode, int code, String message) {
        ObjectNode err = mapper.createObjectNode();
        err.put("code", code);
        err.put("message", message);

        ObjectNode res = mapper.createObjectNode();
        res.put("jsonrpc", "2.0");
        res.set("id", idNode == null ? mapper.nullNode() : idNode);
        res.set("error", err);
        return res;
    }

    private static class MethodNotFoundException extends RuntimeException {
        MethodNotFoundException(String message) {
            super(message);
        }
    }
}
