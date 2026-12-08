package com.campusgpt.backend.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.campusgpt.backend.entity.Document;
import com.campusgpt.backend.entity.DocumentPage;
import com.campusgpt.backend.repository.DocumentRepository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class QdrantVectorStoreService {

    private static final Logger logger =
            LoggerFactory.getLogger(QdrantVectorStoreService.class);
    private static final List<String> INTEGER_FILTER_FIELDS =
            List.of("owner_id", "document_id", "subject_id");
    private static final int CHUNK_SIZE = 800;
    private static final int CHUNK_OVERLAP = 150;
    private static final int POINT_BATCH_SIZE = 64;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final String collection;
    private final int vectorDimensions;

    public QdrantVectorStoreService(
            ObjectMapper objectMapper,
            @Value("${app.qdrant.url:}") String baseUrl,
            @Value("${app.qdrant.api-key:}") String apiKey,
            @Value("${app.qdrant.collection:campusgpt_documents}") String collection,
            @Value("${app.qdrant.vector-dimensions:1024}") int vectorDimensions) {
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl.trim().replaceAll("/+$", "");
        this.apiKey = apiKey.trim();
        this.collection = collection;
        if (vectorDimensions < 1) {
            throw new IllegalArgumentException("Embedding vector dimensions must be positive");
        }
        this.vectorDimensions = vectorDimensions;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isConfigured() {
        return !baseUrl.isBlank();
    }

    public void replaceDocument(
            Document document,
            List<DocumentPage> pages,
            EmbeddingService embeddingService,
            DocumentRepository documentRepository) throws Exception {
        beginDocumentReplacement(document.getId());
        indexDocumentPages(document, pages, embeddingService, documentRepository);
    }

    public void beginDocumentReplacement(Long documentId) throws Exception {
        if (!isConfigured()) {
            throw new IllegalStateException("Qdrant is not configured");
        }
        ensureIntegerPayloadIndexes();
        deleteDocumentPoints(documentId);
    }

    public void indexDocumentPages(
            Document document,
            List<DocumentPage> pages,
            EmbeddingService embeddingService,
            DocumentRepository documentRepository) throws Exception {
        ArrayNode points = objectMapper.createArrayNode();
        for (DocumentPage page : pages) {
            List<String> chunks = chunk(page.getText());
            for (int chunkIndex = 0; chunkIndex < chunks.size(); chunkIndex++) {
                String text = chunks.get(chunkIndex);
                float[] vector = embeddingService.embed(text);
                if (vector.length != vectorDimensions) {
                    throw new IllegalStateException(
                            "Unexpected embedding dimension " + vector.length
                                    + "; configured embeddings must return " + vectorDimensions);
                }

                ObjectNode point = objectMapper.createObjectNode();
                point.put("id", UUID.randomUUID().toString());
                ArrayNode vectorNode = point.putArray("vector");
                for (float value : vector) {
                    vectorNode.add(value);
                }
                ObjectNode payload = point.putObject("payload");
                payload.put("document_id", document.getId());
                payload.put("owner_id", document.getOwner().getId());
                payload.put("subject_id", document.getSubject().getId());
                payload.put("page_number", page.getPageNumber());
                payload.put("chunk_index", chunkIndex);
                payload.put("file_name", document.getFileName());
                payload.put("file_type", document.getContentType());
                if (page.getReferenceType() != null) {
                    payload.put("reference_type", page.getReferenceType());
                }
                if (page.getReferenceLabel() != null) {
                    payload.put("reference_label", page.getReferenceLabel());
                }
                payload.put("text", text);
                points.add(point);
                if (points.size() >= POINT_BATCH_SIZE) {
                    sendPointBatch(points);
                    points.removeAll();
                }
            }
        }

        if (!points.isEmpty()) {
            sendPointBatch(points);
        }
    }

    private void sendPointBatch(ArrayNode points) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.set("points", points);
        send("/collections/" + collection + "/points?wait=true", "PUT", body);
    }

    public void deleteDocument(Long documentId) {
        if (!isConfigured()) {
            return;
        }
        try {
            ensureIntegerPayloadIndexes();
            deleteDocumentPoints(documentId);
        } catch (Exception exception) {
            logger.error("Could not delete Qdrant points for document {} from collection {}",
                    documentId, collection, exception);
            throw new IllegalStateException(
                    "Could not delete document vectors from Qdrant", exception);
        }
    }

    private void deleteDocumentPoints(Long documentId) throws Exception {
        ObjectNode filter = objectMapper.createObjectNode();
        ArrayNode must = filter.putObject("filter").putArray("must");
        ObjectNode match = must.addObject();
        match.put("key", "document_id");
        match.putObject("match").put("value", documentId);
        send("/collections/" + collection + "/points/delete", "POST", filter);
    }

    public List<RetrievedPassage> search(
            Long ownerId, String query, int limit,
            EmbeddingService embeddingService) {
        return search(ownerId, query, limit, embeddingService, null, List.of());
    }

    public List<RetrievedPassage> search(
            Long ownerId,
            String query,
            int limit,
            EmbeddingService embeddingService,
            Long subjectId,
            List<Long> documentIds) {
        if (!isConfigured()) {
            throw new IllegalStateException("Qdrant is not configured");
        }
        try {
            ensureIntegerPayloadIndexes();
            float[] vector = embeddingService.embed(query);
            logger.info("RAG query embedding generated: dimensions={}, collection={}",
                    vector.length, collection);
            if (vector.length != vectorDimensions) {
                throw new IllegalStateException(
                        "Query embedding dimension " + vector.length
                                + " does not match Qdrant collection dimension "
                                + vectorDimensions);
            }

            ObjectNode body = objectMapper.createObjectNode();
            ArrayNode vectorNode = body.putArray("query");
            for (float value : vector) {
                vectorNode.add(value);
            }
            body.put("limit", limit);
            body.put("with_payload", true);
            ObjectNode filter = body.putObject("filter");
            ArrayNode must = filter.putArray("must");
            ObjectNode ownerMatch = must.addObject();
            ownerMatch.put("key", "owner_id");
            ownerMatch.putObject("match").put("value", ownerId);

            if (subjectId != null) {
                ObjectNode subjectMatch = must.addObject();
                subjectMatch.put("key", "subject_id");
                subjectMatch.putObject("match").put("value", subjectId);
            }
            if (documentIds != null && !documentIds.isEmpty()) {
                ObjectNode documentMatch = must.addObject();
                documentMatch.put("key", "document_id");
                ArrayNode selectedIds = documentMatch.putObject("match").putArray("any");
                documentIds.forEach(id -> selectedIds.add(id.longValue()));
            }

            logger.info(
                    "Searching Qdrant collection={} with filter owner_id={}, subject_id={}, "
                            + "documentFilterCount={}, limit={}, score_threshold=none",
                    collection, ownerId, subjectId,
                    documentIds == null ? 0 : documentIds.size(), limit);
            JsonNode response = sendJson(
                    "/collections/" + collection + "/points/query", "POST", body);
            JsonNode results = response.path("result").path("points");
            if (results == null || !results.isArray()) {
                throw new IllegalStateException(
                        "Qdrant search response did not contain a result array");
            }

            List<RetrievedPassage> passages = new ArrayList<>();
            List<String> returnedDocumentPages = new ArrayList<>();
            for (JsonNode result : results) {
                JsonNode payload = result.get("payload");
                if (payload == null) {
                    continue;
                }
                long documentId = payload.path("document_id").asLong();
                int pageNumber = payload.path("page_number").asInt();
                returnedDocumentPages.add(documentId + ":" + pageNumber);
                String text = payload.path("text").asText("");
                if (!text.isBlank()) {
                    RetrievedPassage passage = new RetrievedPassage(
                            documentId,
                            payload.path("subject_id").asLong(),
                            payload.path("file_name").asText("Uploaded document"),
                            pageNumber,
                            payload.path("reference_type").asText(""),
                            payload.path("reference_label").asText(""),
                            text);
                    passages.add(passage);
                }
            }
            logger.info(
                    "Qdrant returned {} points; {} passages contain text; retrieved documentId:page={}",
                    results.size(), passages.size(), returnedDocumentPages);
            return passages;
        } catch (Exception exception) {
            logger.error("RAG search failed for collection={} owner_id={}",
                    collection, ownerId, exception);
            throw new IllegalStateException("Document retrieval failed", exception);
        }
    }

    private JsonNode ensureCollection() throws Exception {
        try {
            return sendJson("/collections/" + collection, "GET", null);
        } catch (IllegalStateException exception) {
            if (!exception.getMessage().contains("HTTP 404")) {
                throw exception;
            }
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.putObject("vectors").put("size", vectorDimensions).put("distance", "Cosine");
        try {
            send("/collections/" + collection, "PUT", body);
        } catch (IllegalStateException createException) {
            try {
                return sendJson("/collections/" + collection, "GET", null);
            } catch (Exception verificationException) {
                createException.addSuppressed(verificationException);
                throw createException;
            }
        }
        return sendJson("/collections/" + collection, "GET", null);
    }

    private void ensureIntegerPayloadIndexes() throws Exception {
        JsonNode collectionInfo = ensureCollection();
        for (String field : INTEGER_FILTER_FIELDS) {
            JsonNode existingIndex = collectionInfo.path("result")
                    .path("payload_schema").path(field);
            if (existingIndex.isObject()) {
                verifyIntegerIndex(field, existingIndex);
                logger.info("Qdrant integer payload index already exists: collection={}, field={}",
                        collection, field);
                continue;
            }

            ObjectNode body = objectMapper.createObjectNode();
            body.put("field_name", field);
            body.put("field_schema", "integer");
            try {
                send("/collections/" + collection + "/index?wait=true", "PUT", body);
            } catch (IllegalStateException createException) {
                JsonNode refreshedInfo = ensureCollection();
                JsonNode concurrentIndex = refreshedInfo.path("result")
                        .path("payload_schema").path(field);
                if (!concurrentIndex.isObject()
                        || !"integer".equals(concurrentIndex.path("data_type").asText())) {
                    throw createException;
                }
                collectionInfo = refreshedInfo;
                logger.info(
                        "Qdrant integer payload index was created concurrently: collection={}, field={}",
                        collection, field);
                continue;
            }

            collectionInfo = ensureCollection();
            JsonNode createdIndex = collectionInfo.path("result")
                    .path("payload_schema").path(field);
            verifyIntegerIndex(field, createdIndex);
            logger.info("Created and verified Qdrant integer payload index: collection={}, field={}",
                    collection, field);
        }
    }

    private void verifyIntegerIndex(String field, JsonNode index) {
        String actualType = index.path("data_type").asText("");
        if (!"integer".equals(actualType)) {
            throw new IllegalStateException(
                    "Qdrant payload field " + field + " has index type "
                            + (actualType.isBlank() ? "<unknown>" : actualType)
                            + "; expected integer. Existing index was not modified.");
        }
    }

    private JsonNode sendJson(String path, String method, ObjectNode body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json");
        if (!apiKey.isBlank()) {
            builder.header("api-key", apiKey);
        }

        HttpRequest request = switch (method) {
            case "GET" -> builder.GET().build();
            case "PUT" -> builder.PUT(HttpRequest.BodyPublishers.ofString(
                    objectMapper.writeValueAsString(body))).build();
            default -> builder.POST(HttpRequest.BodyPublishers.ofString(
                    objectMapper.writeValueAsString(body))).build();
        };
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String errorBody = sanitizeErrorBody(response.body());
            String message = "Qdrant request failed with HTTP " + response.statusCode()
                    + " for " + method + " " + path + ": " + errorBody;
            logger.error("{}", message);
            throw new IllegalStateException(message);
        }
        return objectMapper.readTree(response.body());
    }

    private String sanitizeErrorBody(String body) {
        if (body == null || body.isBlank()) {
            return "<empty response body>";
        }
        String sanitized = body
                .replaceAll("(?i)(Bearer\\s+)[A-Za-z0-9._~+/-]+=*", "$1[REDACTED]")
                .replaceAll(
                        "(?i)(\"?(?:api[-_]?key|authorization|token|secret|password)\"?\\s*[:=]\\s*\")([^\"]*)(\")",
                        "$1[REDACTED]$3")
                .replaceAll(
                        "(?i)(api[-_]?key|authorization|token|secret|password)(\\s*[:=]\\s*['\"]?)[^\\s,'\"}]+",
                        "$1$2[REDACTED]");
        int maxLength = 2000;
        if (sanitized.length() > maxLength) {
            sanitized = sanitized.substring(0, maxLength) + "...";
        }
        return sanitized;
    }

    private void send(String path, String method, ObjectNode body) throws Exception {
        sendJson(path, method, body);
    }

    private List<String> chunk(String text) {
        List<String> chunks = new ArrayList<>();
        String normalized = text.replaceAll("\\s+", " ").trim();
        int start = 0;
        while (start < normalized.length()) {
            int end = Math.min(normalized.length(), start + CHUNK_SIZE);
            if (end < normalized.length()) {
                int breakAt = normalized.lastIndexOf(' ', end);
                if (breakAt > start + CHUNK_SIZE / 2) {
                    end = breakAt;
                }
            }
            chunks.add(normalized.substring(start, end).trim());
            if (end >= normalized.length()) {
                break;
            }
            start = Math.max(0, end - CHUNK_OVERLAP);
        }
        return chunks;
    }

    public record RetrievedPassage(
            Long documentId,
            Long subjectId,
            String fileName,
            int pageNumber,
            String referenceType,
            String referenceLabel,
            String text) {
        public RetrievedPassage(
                Long documentId,
                Long subjectId,
                String fileName,
                int pageNumber,
                String text) {
            this(documentId, subjectId, fileName, pageNumber, "page",
                    Integer.toString(pageNumber), text);
        }
    }
}
