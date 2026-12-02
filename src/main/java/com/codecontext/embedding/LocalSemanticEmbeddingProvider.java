package com.codecontext.embedding;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zero-dependency pure-Java semantic embedding generator tailored for source code and natural-language queries.
 * Combines code-aware identifier splitting (camelCase/snake_case), software concept expansion clusters,
 * character trigrams, and signed feature projection into a normalized 384-dimensional vector.
 */
public class LocalSemanticEmbeddingProvider implements EmbeddingProvider {

    public static final int DEFAULT_DIMENSION = 384;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*|[0-9]+");

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "was", "were", "be", "to", "of", "and", "or",
            "in", "on", "for", "with", "that", "this", "it", "how", "what", "where", "when",
            "does", "do", "can", "from", "by", "as", "at", "into", "public", "private", "protected",
            "static", "final", "void", "return", "var", "let", "const"
    );

    /**
     * Semantic concept hubs so natural-language queries ("user login", "persist data", "retry failed requests")
     * align geometrically with related code identifiers ("authenticate", "JwtToken", "Repository", "backoff").
     */
    private static final Map<String, List<String>> CONCEPT_CLUSTERS = Map.ofEntries(
            Map.entry("concept_auth", List.of("auth", "authentication", "authorize", "login", "logout", "signin", "signup",
                    "jwt", "token", "bearer", "oauth", "session", "credential", "password", "hash", "bcrypt", "security", "principal", "role", "permission")),
            Map.entry("concept_db", List.of("database", "db", "sql", "jdbc", "jpa", "hibernate", "entity", "table", "column",
                    "repository", "dao", "store", "persist", "persistence", "query", "select", "insert", "update", "delete", "transaction", "h2", "sqlite", "postgres")),
            Map.entry("concept_http", List.of("http", "rest", "api", "endpoint", "controller", "route", "router", "request",
                    "response", "header", "status", "json", "payload", "dto", "servlet", "handler", "client", "fetch", "webhook")),
            Map.entry("concept_search", List.of("search", "query", "index", "semantic", "vector", "embedding", "similarity",
                    "cosine", "keyword", "bm25", "lucene", "hybrid", "rank", "ranking", "rrf", "retrieve", "retrieval")),
            Map.entry("concept_cache", List.of("cache", "caching", "redis", "memoize", "ttl", "evict", "eviction", "lru", "inmemory")),
            Map.entry("concept_error", List.of("error", "exception", "fail", "failure", "fault", "retry", "backoff", "recover",
                    "recovery", "fallback", "graceful", "timeout", "circuit", "breaker", "validate", "validation")),
            Map.entry("concept_async", List.of("async", "await", "thread", "executor", "future", "completable", "queue",
                    "worker", "background", "schedule", "cron", "event", "publish", "subscribe", "kafka", "stream")),
            Map.entry("concept_parse", List.of("parse", "parser", "ast", "syntax", "lexer", "token", "chunk", "split",
                    "tree", "visit", "visitor", "extract", "scanner", "scan", "symbol", "metadata")),
            Map.entry("concept_payment", List.of("pay", "payment", "invoice", "billing", "charge", "stripe", "checkout",
                    "order", "cart", "price", "discount", "tax", "refund", "currency", "ledger")),
            Map.entry("concept_test", List.of("test", "unit", "integration", "assert", "mock", "stub", "fixture", "verify", "spec")),
            Map.entry("concept_config", List.of("config", "configuration", "settings", "env", "environment", "property", "properties", "yaml", "option"))
    );

    private final int dimension;

    public LocalSemanticEmbeddingProvider() {
        this(DEFAULT_DIMENSION);
    }

    public LocalSemanticEmbeddingProvider(int dimension) {
        this.dimension = dimension;
    }

    @Override
    public String name() {
        return "local-semantic-v1";
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public float[] embed(String text) {
        if (text == null) {
            throw new EmbeddingException("Cannot embed null text");
        }
        float[] vector = new float[dimension];
        List<String> tokens = tokenizeCodeAndProse(text);
        if (tokens.isEmpty()) {
            return vector;
        }

        for (int i = 0; i < tokens.size(); i++) {
            String tok = tokens.get(i);
            addHashedFeature(vector, "tok:" + tok, 1.4f);

            // Simple stem normalization for plurals / -ing / -ed
            String stem = lightStem(tok);
            if (!stem.equals(tok)) {
                addHashedFeature(vector, "stem:" + stem, 1.0f);
            }

            // Semantic concept cluster projection
            for (Map.Entry<String, List<String>> entry : CONCEPT_CLUSTERS.entrySet()) {
                if (entry.getValue().contains(tok) || entry.getValue().contains(stem)) {
                    addHashedFeature(vector, entry.getKey(), 2.2f);
                }
            }

            // Bigram phrase signal
            if (i + 1 < tokens.size()) {
                addHashedFeature(vector, "bi:" + tok + "_" + tokens.get(i + 1), 0.9f);
            }

            // Character trigrams for fuzzy / partial identifier alignment
            if (tok.length() >= 4) {
                for (int c = 0; c <= tok.length() - 3; c++) {
                    addHashedFeature(vector, "tri:" + tok.substring(c, c + 3), 0.25f);
                }
            }
        }

        return VectorMath.normalize(vector);
    }

    public static List<String> tokenizeCodeAndProse(String text) {
        List<String> out = new ArrayList<>();
        Matcher matcher = TOKEN_PATTERN.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group();
            for (String sub : splitIdentifier(raw)) {
                String lower = sub.toLowerCase(Locale.ROOT);
                if (lower.length() >= 2 && !STOP_WORDS.contains(lower)) {
                    out.add(lower);
                }
            }
        }
        return out;
    }

    public static List<String> splitIdentifier(String identifier) {
        List<String> parts = new ArrayList<>();
        for (String snakePart : identifier.split("_+")) {
            if (snakePart.isEmpty()) {
                continue;
            }
            // Split camelCase and acronym boundaries (e.g. parseHTMLDoc -> parse, HTML, Doc)
            String[] camelParts = snakePart.split("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])");
            for (String p : camelParts) {
                if (!p.isEmpty()) {
                    parts.add(p);
                }
            }
        }
        return parts;
    }

    private static String lightStem(String token) {
        if (token.length() > 5 && token.endsWith("ing")) {
            return token.substring(0, token.length() - 3);
        }
        if (token.length() > 5 && token.endsWith("tion")) {
            return token.substring(0, token.length() - 4);
        }
        if (token.length() > 4 && token.endsWith("ed")) {
            return token.substring(0, token.length() - 2);
        }
        if (token.length() > 4 && token.endsWith("es")) {
            return token.substring(0, token.length() - 2);
        }
        if (token.length() > 3 && token.endsWith("s") && !token.endsWith("ss")) {
            return token.substring(0, token.length() - 1);
        }
        return token;
    }

    private void addHashedFeature(float[] vector, String feature, float weight) {
        long h1 = fnv1a64(feature);
        int idx1 = (int) (Math.floorMod(h1, dimension));
        float sign1 = ((h1 >>> 63) == 0) ? 1.0f : -1.0f;
        vector[idx1] += sign1 * weight;

        long h2 = fnv1a64("s2:" + feature);
        int idx2 = (int) (Math.floorMod(h2, dimension));
        float sign2 = ((h2 >>> 63) == 0) ? 1.0f : -1.0f;
        vector[idx2] += sign2 * (weight * 0.5f);
    }

    private static long fnv1a64(String input) {
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        long hash = 0xcbf29ce484222325L;
        for (byte b : bytes) {
            hash ^= (b & 0xff);
            hash *= 0x100000001b3L;
        }
        return hash;
    }
}
