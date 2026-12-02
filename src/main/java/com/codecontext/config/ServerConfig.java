package com.codecontext.config;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Runtime configuration for the Code Context MCP Server.
 */
public record ServerConfig(
        Path defaultRepoPath,
        Path dataDirectory,
        EmbeddingConfig embeddingConfig,
        long maxFileSizeBytes,
        int defaultTopK,
        List<String> extraIgnorePatterns
) {
    public static ServerConfig defaultConfig() {
        String repoEnv = System.getenv().getOrDefault("CODE_CONTEXT_REPO", "");
        Path defaultRepo = repoEnv.isBlank() ? null : Paths.get(repoEnv).toAbsolutePath().normalize();

        String dataEnv = System.getenv().getOrDefault("CODE_CONTEXT_DATA_DIR", "");
        Path dataDir = dataEnv.isBlank()
                ? Paths.get(System.getProperty("user.home"), ".code-context-mcp").toAbsolutePath().normalize()
                : Paths.get(dataEnv).toAbsolutePath().normalize();

        return new ServerConfig(
                defaultRepo,
                dataDir,
                EmbeddingConfig.fromEnvironment(),
                1_048_576L, // 1 MB max per source file
                10,
                List.of()
        );
    }

    public static ServerConfig forTesting(Path repoPath, Path dataDirectory) {
        return new ServerConfig(
                repoPath.toAbsolutePath().normalize(),
                dataDirectory.toAbsolutePath().normalize(),
                EmbeddingConfig.localDefault(),
                1_048_576L,
                10,
                List.of()
        );
    }

    public Path databaseFilePrefix() {
        return dataDirectory.resolve("context-db");
    }

    public Path luceneDirectory() {
        return dataDirectory.resolve("lucene-index");
    }
}
