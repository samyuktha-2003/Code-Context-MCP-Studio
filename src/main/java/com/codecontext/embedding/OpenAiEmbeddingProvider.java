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
 * Generates embeddings via an OpenAI-compatible /v1/embeddings endpoint.
 */
public class OpenAiEmbeddingProvider implements EmbeddingProvider {

    private final String endpointUrl;
    private final String modelName;
    private final String apiKey;
    private final HttpClient httpClient;
    private final ObjectMapper mapper;
    private volatile int detectedDimension = 1536;

    public OpenAiEmbeddingProvider(String endpointUrl, String modelName, String apiKey) {
        this.endpointUrl = endpointUrl;
        this.modelName = modelName;
        this.apiKey = apiKey;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.mapper = new ObjectMapper();
    }

    @Override
    public String name() {
        return "openai:" + modelName;
    }

    @Override
    public int dimension() {
        return detectedDimension;
    }

    @Override
    public float[] embed(String text) throws EmbeddingException {
        if (apiKey == null || apiKey.isBlank()) {
            throw new EmbeddingException("OpenAI embedding API key is not configured");
        }
        try {
            String body = mapper.writeValueAsString(Map.of(
                    "model", modelName,
                    "input", text
            ));
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(endpointUrl))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new EmbeddingException("OpenAI embeddings HTTP " + response.statusCode() + ": " + response.body());
            }

            JsonNode root = mapper.readTree(response.body());
            JsonNode data = root.get("data");
            if (data == null || !data.isArray() || data.isEmpty() || !data.get(0).has("embedding")) {
                throw new EmbeddingException("Invalid OpenAI embedding payload");
            }
            JsonNode vecNode = data.get(0).get("embedding");
            float[] vec = new float[vecNode.size()];
            for (int i = 0; i < vecNode.size(); i++) {
                vec[i] = (float) vecNode.get(i).asDouble();
            }
            detectedDimension = vec.length;
            return VectorMath.normalize(vec);
        } catch (EmbeddingException e) {
            throw e;
        } catch (Exception e) {
            throw new EmbeddingException("OpenAI embedding request failed: " + e.getMessage(), e);
        }
    }
}
