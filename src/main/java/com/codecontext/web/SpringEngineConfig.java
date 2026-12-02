package com.codecontext.web;

import com.codecontext.config.EmbeddingConfig;
import com.codecontext.config.ServerConfig;
import com.codecontext.mcp.McpJsonRpcHandler;
import com.codecontext.mcp.McpToolRegistry;
import com.codecontext.service.CodeContextEngine;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Spring configuration wiring the CodeContextEngine, MCP JSON-RPC handler, and Jackson mapper.
 */
@Configuration
public class SpringEngineConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @Bean
    public ServerConfig serverConfig(
            @Value("${codecontext.default-repo:}") String defaultRepo,
            @Value("${codecontext.data-dir:}") String dataDir,
            @Value("${codecontext.embedding-provider:LOCAL}") String providerType,
            @Value("${codecontext.embedding-model:code-semantic-local-v1}") String modelName,
            @Value("${codecontext.embedding-url:}") String embeddingUrl,
            @Value("${codecontext.embedding-fallback:true}") boolean fallback) {

        Path repoPath = (defaultRepo == null || defaultRepo.isBlank())
                ? null : Paths.get(defaultRepo).toAbsolutePath().normalize();

        Path resolvedDataDir = (dataDir == null || dataDir.isBlank())
                ? Paths.get(System.getProperty("user.home"), ".code-context-mcp").toAbsolutePath().normalize()
                : Paths.get(dataDir).toAbsolutePath().normalize();

        EmbeddingConfig.ProviderType type;
        try {
            type = EmbeddingConfig.ProviderType.valueOf(providerType.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            type = EmbeddingConfig.ProviderType.LOCAL;
        }

        String defaultEndpoint = switch (type) {
            case OLLAMA -> "http://localhost:11434/api/embed";
            case OPENAI -> "https://api.openai.com/v1/embeddings";
            case LOCAL -> "";
        };
        String effectiveUrl = (embeddingUrl == null || embeddingUrl.isBlank()) ? defaultEndpoint : embeddingUrl;
        String apiKey = System.getenv().getOrDefault("CODE_CONTEXT_EMBEDDING_API_KEY",
                System.getenv().getOrDefault("OPENAI_API_KEY", ""));

        EmbeddingConfig embConfig = new EmbeddingConfig(type, effectiveUrl, modelName, apiKey, 384, fallback);
        return new ServerConfig(repoPath, resolvedDataDir, embConfig, 1_048_576L, 10, List.of());
    }

    @Bean(destroyMethod = "close")
    public CodeContextEngine codeContextEngine(ServerConfig serverConfig) {
        return new CodeContextEngine(serverConfig);
    }

    @Bean
    public McpToolRegistry mcpToolRegistry(CodeContextEngine engine, ObjectMapper objectMapper) {
        return new McpToolRegistry(engine, objectMapper);
    }

    @Bean
    public McpJsonRpcHandler mcpJsonRpcHandler(McpToolRegistry toolRegistry, ObjectMapper objectMapper) {
        return new McpJsonRpcHandler(toolRegistry, objectMapper);
    }
}
