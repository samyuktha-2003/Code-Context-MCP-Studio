package com.codecontext.embedding;

import com.codecontext.config.EmbeddingConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the configured EmbeddingProvider, optionally wrapping remote providers with a local fallback.
 */
public final class EmbeddingProviderFactory {

    private static final Logger LOG = LoggerFactory.getLogger(EmbeddingProviderFactory.class);

    private EmbeddingProviderFactory() {
    }

    public static EmbeddingProvider create(EmbeddingConfig config) {
        LocalSemanticEmbeddingProvider local = new LocalSemanticEmbeddingProvider(config.dimension());
        EmbeddingProvider primary = switch (config.providerType()) {
            case OLLAMA -> new OllamaEmbeddingProvider(config.endpointUrl(), config.modelName());
            case OPENAI -> new OpenAiEmbeddingProvider(config.endpointUrl(), config.modelName(), config.apiKey());
            case LOCAL -> local;
        };

        if (config.providerType() == EmbeddingConfig.ProviderType.LOCAL || !config.fallbackToLocalOnFailure()) {
            return primary;
        }
        return new FallbackEmbeddingProvider(primary, local);
    }

    /**
     * Resilient wrapper that falls back to local semantic embeddings if the remote provider fails.
     */
    public static class FallbackEmbeddingProvider implements EmbeddingProvider {
        private final EmbeddingProvider primary;
        private final EmbeddingProvider fallback;
        private volatile boolean degraded = false;

        public FallbackEmbeddingProvider(EmbeddingProvider primary, EmbeddingProvider fallback) {
            this.primary = primary;
            this.fallback = fallback;
        }

        @Override
        public String name() {
            return degraded ? primary.name() + " (fallback->" + fallback.name() + ")" : primary.name();
        }

        @Override
        public int dimension() {
            return degraded ? fallback.dimension() : primary.dimension();
        }

        @Override
        public float[] embed(String text) throws EmbeddingException {
            if (!degraded) {
                try {
                    return primary.embed(text);
                } catch (EmbeddingException e) {
                    LOG.warn("Primary embedding provider '{}' failed ({}); falling back to '{}'",
                            primary.name(), e.getMessage(), fallback.name());
                    degraded = true;
                }
            }
            return fallback.embed(text);
        }
    }
}
