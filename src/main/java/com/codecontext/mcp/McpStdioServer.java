package com.codecontext.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * STDIO newline-delimited JSON-RPC 2.0 transport for MCP clients (Antigravity, Claude Desktop, Cursor, MCP Inspector).
 */
public class McpStdioServer {

    private static final Logger LOG = LoggerFactory.getLogger(McpStdioServer.class);

    private final McpJsonRpcHandler handler;
    private final ObjectMapper mapper;

    public McpStdioServer(McpJsonRpcHandler handler, ObjectMapper mapper) {
        this.handler = handler;
        this.mapper = mapper;
    }

    public void runLoop(InputStream in, OutputStream out) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));

        LOG.info("Code Context MCP Server listening on STDIO");
        String line;
        while ((line = reader.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            Optional<ObjectNode> response = handler.handleMessage(trimmed);
            if (response.isPresent()) {
                writer.write(mapper.writeValueAsString(response.get()));
                writer.newLine();
                writer.flush();
            }
        }
        LOG.info("STDIO stream closed; shutting down MCP Server");
    }
}
