package com.sivavaka.solr.plugins;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

public class OllamaEmbeddingService {
    private final String apiUrl;
    private final String model;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OllamaEmbeddingService(String apiUrl, String model) {
        this.apiUrl = apiUrl;
        this.model = model;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public float[] getEmbedding(String text) throws Exception {
        Map<String, String> requestBody = Map.of("model", model, "input", text);
        String json = objectMapper.writeValueAsString(requestBody);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(apiUrl))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .timeout(Duration.ofSeconds(10))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new RuntimeException("Ollama API failed: " + response.body());
        }

        // Parsing Ollama's response: {"embeddings": [[0.1, 0.2...]]} or {"embedding": [0.1...]}
        // Note: Ollama /api/embed returns "embeddings" (plural) for the input list
        Map<String, Object> respMap = objectMapper.readValue(response.body(), Map.of().getClass());
        java.util.List<Double> list = ((java.util.List<java.util.List<Double>>) respMap.get("embeddings")).get(0);

        float[] vector = new float[list.size()];
        for (int i = 0; i < list.size(); i++) vector[i] = list.get(i).floatValue();
        return vector;
    }
}
