package com.codecontext.embedding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Generates embeddings via a local or remote Ollama server (/api/embed).
 */
public class OllamaEmbeddingProvider implements EmbeddingProvider {

    private final String endpointUrl;
    private final String modelName;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private volatile int detectedDimension = 768;

    public OllamaEmbeddingProvider(String endpointUrl, String modelName) {
        this.endpointUrl = endpointUrl;
        this.modelName = modelName;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        this.mapper = new ObjectMapper();
    }

    @Override
    public String name() {
        return "ollama:" + modelName;
    }

    @Override
    public int dimension() {
        return detectedDimension;
    }

    @Override
    public float[] embed(String text) throws EmbeddingException {
        try {
            String body = mapper.writeValueAsString(Map.of(
                    "model", modelName,
                    "input", text
            ));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpointUrl))
                    .timeout(Duration.ofSeconds(15))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new EmbeddingException("Ollama HTTP " + response.statusCode() + ": " + response.body());
            }

            JsonNode root = mapper.readTree(response.body());
            JsonNode vecNode = root.has("embeddings") && root.get("embeddings").isArray() && !root.get("embeddings").isEmpty()
                    ? root.get("embeddings").get(0)
                    : root.get("embedding");

            if (vecNode == null || !vecNode.isArray() || vecNode.isEmpty()) {
                throw new EmbeddingException("Invalid Ollama embedding payload");
            }
            float[] vec = new float[vecNode.size()];
            for (int i = 0; i < vecNode.size(); i++) {
                vec[i] = (float) vecNode.get(i).asDouble();
            }
            detectedDimension = vec.length;
            return VectorMath.normalize(vec);
        } catch (EmbeddingException e) {
            throw e;
        } catch (Exception e) {
            throw new EmbeddingException("Ollama embedding request failed (" + endpointUrl + "): " + e.getMessage(), e);
        }
    }
}
