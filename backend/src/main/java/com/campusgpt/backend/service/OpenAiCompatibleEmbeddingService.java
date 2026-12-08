package com.campusgpt.backend.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
@ConditionalOnProperty(name = "app.embeddings.provider", havingValue = "openai-compatible")
public class OpenAiCompatibleEmbeddingService implements EmbeddingService {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final String model;

    public OpenAiCompatibleEmbeddingService(
            ObjectMapper objectMapper,
            @Value("${app.embeddings.openai-compatible.base-url:}") String baseUrl,
            @Value("${app.embeddings.openai-compatible.api-key:}") String apiKey,
            @Value("${app.embeddings.openai-compatible.model:}") String model) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey.trim();
        this.model = model.trim();
        if (this.baseUrl.isBlank() || this.model.isBlank()) {
            throw new IllegalArgumentException(
                    "Embedding API base URL and model are required for openai-compatible embeddings");
        }
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public float[] embed(String text) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        body.put("input", text);

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/embeddings"))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json");
        if (!apiKey.isBlank()) {
            requestBuilder.header("Authorization", "Bearer " + apiKey);
        }
        HttpRequest request = requestBuilder
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "Embedding API request failed with HTTP " + response.statusCode());
        }

        JsonNode vector = objectMapper.readTree(response.body())
                .path("data").path(0).path("embedding");
        if (!vector.isArray() || vector.isEmpty()) {
            throw new IllegalStateException("Embedding API returned no embedding vector");
        }
        List<Float> values = new ArrayList<>(vector.size());
        for (JsonNode value : vector) {
            if (!value.isNumber()) {
                throw new IllegalStateException("Embedding API returned a non-numeric vector value");
            }
            values.add(value.floatValue());
        }
        float[] result = new float[values.size()];
        for (int index = 0; index < values.size(); index++) {
            result[index] = values.get(index);
        }
        return result;
    }
}
