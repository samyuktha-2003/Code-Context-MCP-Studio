package com.codecontext;

import com.codecontext.mcp.McpJsonRpcHandler;
import com.codecontext.mcp.McpStdioServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.util.Arrays;

/**
 * Entry point supporting:
 * 1) Default Web + REST + MCP HTTP mode (serving the React UI and /mcp endpoint on port 8080)
 * 2) STDIO MCP Server mode via `--mcp-stdio` (for Claude Desktop, Cursor, Antigravity, MCP Inspector)
 */
@SpringBootApplication
public class CodeContextApplication {

    public static void main(String[] args) throws Exception {
        boolean stdioMode = Arrays.asList(args).contains("--mcp-stdio");

        SpringApplication app = new SpringApplication(CodeContextApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        if (stdioMode) {
            app.setWebApplicationType(WebApplicationType.NONE);
        }

        ConfigurableApplicationContext ctx = app.run(args);
        if (stdioMode) {
            try {
                McpJsonRpcHandler handler = ctx.getBean(McpJsonRpcHandler.class);
                ObjectMapper mapper = ctx.getBean(ObjectMapper.class);
                new McpStdioServer(handler, mapper).runLoop(System.in, System.out);
            } finally {
                ctx.close();
            }
        }
    }
}
