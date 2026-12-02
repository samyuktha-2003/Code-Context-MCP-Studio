package com.codecontext.config;

/**
 * Configuration for selecting and parameterizing the vector embedding provider.
 */
public record EmbeddingConfig(
        ProviderType providerType,
        String endpointUrl,
        String modelName,
        String apiKey,
        int dimension,
        boolean fallbackToLocalOnFailure
) {
    public enum ProviderType {
        LOCAL,
        OLLAMA,
        OPENAI
    }

    public static EmbeddingConfig localDefault() {
        return new EmbeddingConfig(ProviderType.LOCAL, "", "code-semantic-local-v1", "", 384, false);
    }

    public static EmbeddingConfig fromEnvironment() {
        String rawType = System.getenv().getOrDefault("CODE_CONTEXT_EMBEDDING_PROVIDER", "LOCAL").trim().toUpperCase();
        ProviderType type;
        try {
            type = ProviderType.valueOf(rawType);
        } catch (IllegalArgumentException e) {
            type = ProviderType.LOCAL;
        }

        String defaultEndpoint = switch (type) {
            case OLLAMA -> "http://localhost:11434/api/embed";
            case OPENAI -> "https://api.openai.com/v1/embeddings";
            case LOCAL -> "";
        };
        String defaultModel = switch (type) {
            case OLLAMA -> "nomic-embed-text";
            case OPENAI -> "text-embedding-3-small";
            case LOCAL -> "code-semantic-local-v1";
        };

        String endpoint = System.getenv().getOrDefault("CODE_CONTEXT_EMBEDDING_URL", defaultEndpoint);
        String model = System.getenv().getOrDefault("CODE_CONTEXT_EMBEDDING_MODEL", defaultModel);
        String apiKey = System.getenv().getOrDefault("CODE_CONTEXT_EMBEDDING_API_KEY",
                System.getenv().getOrDefault("OPENAI_API_KEY", ""));
        boolean fallback = Boolean.parseBoolean(
                System.getenv().getOrDefault("CODE_CONTEXT_EMBEDDING_FALLBACK", "true"));

        return new EmbeddingConfig(type, endpoint, model, apiKey, 384, fallback);
    }
}
