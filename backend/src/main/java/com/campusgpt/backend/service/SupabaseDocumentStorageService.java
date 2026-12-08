package com.campusgpt.backend.service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import com.campusgpt.backend.exception.ResourceNotFoundException;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnProperty(name = "app.documents.storage-provider", havingValue = "supabase")
public class SupabaseDocumentStorageService implements DocumentStorageService {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final String bucket;

    public SupabaseDocumentStorageService(
            ObjectMapper objectMapper,
            @Value("${app.documents.supabase.url:}") String baseUrl,
            @Value("${app.documents.supabase.key:}") String apiKey,
            @Value("${app.documents.supabase.bucket:}") String bucket) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey.trim();
        this.bucket = bucket.trim();
        if (this.baseUrl.isBlank() || this.apiKey.isBlank() || this.bucket.isBlank()) {
            throw new IllegalArgumentException(
                    "Supabase URL, service key, and bucket are required for Supabase document storage");
        }
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public void store(String storageKey, Path source) throws IOException {
        HttpRequest request = authorizedRequest(objectUri(storageKey))
                .header("Content-Type", "application/octet-stream")
                .POST(HttpRequest.BodyPublishers.ofFile(source))
                .build();
        HttpResponse<Void> response = send(request, HttpResponse.BodyHandlers.discarding());
        requireSuccess(response.statusCode(), "upload");
    }

    @Override
    public Resource getResource(String storageKey) throws IOException {
        HttpRequest request = authorizedRequest(objectUri(storageKey)).GET().build();
        HttpResponse<InputStream> response = send(
                request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() == 404) {
            response.body().close();
            throw new ResourceNotFoundException("Document file not found");
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            response.body().close();
            throw storageFailure("download", response.statusCode());
        }
        return new InputStreamResource(response.body());
    }

    @Override
    public StoredDocumentFile openForProcessing(String storageKey) throws IOException {
        Path temporaryFile = Files.createTempFile("campusgpt-document-", ".tmp");
        try {
            Resource resource = getResource(storageKey);
            try (InputStream input = resource.getInputStream()) {
                Files.copy(input, temporaryFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            return new StoredDocumentFile(temporaryFile, true);
        } catch (IOException | RuntimeException exception) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (IOException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }

    @Override
    public void delete(String storageKey) throws IOException {
        String body = objectMapper.createObjectNode()
                .putArray("prefixes")
                .add(storageKey)
                .toString();
        HttpRequest request = authorizedRequest(bucketUri())
                .header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<Void> response = send(request, HttpResponse.BodyHandlers.discarding());
        requireSuccess(response.statusCode(), "delete");
    }

    private HttpRequest.Builder authorizedRequest(String uri) {
        return HttpRequest.newBuilder()
                .uri(URI.create(uri))
                .timeout(Duration.ofSeconds(120))
                .header("Authorization", "Bearer " + apiKey)
                .header("apikey", apiKey);
    }

    private String objectUri(String storageKey) {
        return baseUrl + "/storage/v1/object/" + encodeSegment(bucket)
                + "/" + encodeSegment(storageKey);
    }

    private String bucketUri() {
        return baseUrl + "/storage/v1/object/" + encodeSegment(bucket);
    }

    private String encodeSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private <T> HttpResponse<T> send(
            HttpRequest request, HttpResponse.BodyHandler<T> bodyHandler) throws IOException {
        try {
            return httpClient.send(request, bodyHandler);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Supabase document storage request was interrupted", exception);
        }
    }

    private void requireSuccess(int statusCode, String operation) throws IOException {
        if (statusCode < 200 || statusCode >= 300) {
            throw storageFailure(operation, statusCode);
        }
    }

    private IOException storageFailure(String operation, int statusCode) {
        return new IOException(
                "Supabase document storage " + operation + " failed with HTTP " + statusCode);
    }
}
