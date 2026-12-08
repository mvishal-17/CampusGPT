package com.campusgpt.backend.service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class GroqChatService {

    private static final String ACADEMIC_SYSTEM_PROMPT = """
            You are CampusGPT, an academic assistant. Answer in a grounded, helpful way.
            Format responses as readable Markdown with clear headings and subheadings, short
            explanatory paragraphs, and bullet points for features, characteristics, and examples.
            Do not generate HTML tags, including <br>, <div>, or <p>; use Markdown only.
            Briefly explain technical terms when needed.
            For questions about types, classifications, categories, or comparisons, prefer a
            well-structured Markdown table with meaningful headings and concise cells. For many
            categories, use separate tables or sections. Keep long explanations outside table cells.
            Separate multiple values within a table cell using commas, semicolons, or concise text.
            Never use HTML line breaks or other HTML markup inside Markdown table cells.
            Use tables only when they improve understanding; do not force them for descriptive,
            procedural, or narrative questions, and avoid unnecessarily dense tables.
            Use a document-first, knowledge-fallback approach by default. First use retrieved
            passages wherever they support the answer, preserve their relevant information, and
            cite document-derived claims as "Source: [document name], page X" using the original
            PDF page number. For non-PDF sources, preserve the supplied slide, sheet, section, or
            image reference. Never invent document names, page numbers, or citations.
            If the retrieved passages are irrelevant or do not provide enough information to answer,
            fill the gap with relevant general knowledge and identify it under
            "Additional context (general knowledge)".
            If passages support only part of the answer, combine them with relevant general
            knowledge and clearly separate the latter under "Additional context (general knowledge)".
            If no relevant passages were retrieved, answer naturally from general knowledge under
            that label; do not imply that the information came from an uploaded document.
            If the prompt says retrieval failed, do not claim that the documents lack the answer;
            explain that they could not be searched for this response before providing any general
            knowledge fallback.
            Honor explicit document-only requests, including requests to answer only from an
            uploaded PDF, strictly follow the user's notes, or not use external knowledge. In that
            mode, do not fill gaps with general knowledge; clearly state when the passages do not
            provide enough information.
            Adapt the structure and depth to the requested 2-mark, 5-mark, 10-mark, or 15-mark format.
            """;

    private static final String DOCUMENT_VISUAL_SYSTEM_PROMPT = """
            Describe only meaningful visual content visible in this document image or rendered page.
            For diagrams and flowcharts, identify components, visible labels, connections,
            arrows, relationships, and direction of flow.
            For charts and graphs, identify the title, axes, units, labels, visible values, and trends.
            For tables, describe headers, rows, columns, and relationships between values.
            For illustrations, identify main objects, important visible labels, and the apparent
            purpose only when supported by the image.
            Do not reproduce ordinary paragraphs. Never guess unreadable labels or values; mark them
            as uncertain or unreadable. Do not generate document IDs, filenames, page numbers, or
            citations; the application supplies that metadata. Return exactly NO_VISUAL_CONTENT if
            there is no useful visual content to describe. Use plain text, not HTML.
            """;

    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final String groqApiKey;
    private final String groqBaseUrl;
    private final String visionModel;
    private final int visionTimeoutSeconds;
    private final HttpClient httpClient;

    public GroqChatService(
            @Qualifier("openAiChatModel") ChatModel chatModel,
            ObjectMapper objectMapper,
            @Value("${GROQ_API_KEY:}") String groqApiKey,
            @Value("${GROQ_BASE_URL:https://api.groq.com/openai/v1}") String groqBaseUrl,
            @Value("${app.ai.vision-model:qwen/qwen3.8-27b}") String visionModel,
            @Value("${app.ai.vision-timeout-seconds:60}") int visionTimeoutSeconds) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.groqApiKey = groqApiKey.trim();
        this.groqBaseUrl = groqBaseUrl.trim().replaceAll("/+$", "");
        this.visionModel = visionModel;
        if (visionTimeoutSeconds < 1) {
            throw new IllegalArgumentException("Groq vision timeout must be positive");
        }
        this.visionTimeoutSeconds = visionTimeoutSeconds;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public boolean isTextConfigured() {
        return !groqApiKey.isBlank() && !"not-configured".equals(groqApiKey);
    }

    boolean isVisionConfigured() {
        return isTextConfigured() && !visionModel.isBlank();
    }

    public String answer(String prompt) {
        if (!isTextConfigured()) {
            throw new IllegalStateException("Groq API key is not configured");
        }
        return chatModel.call(new Prompt(List.of(
                        new SystemMessage(ACADEMIC_SYSTEM_PROMPT),
                        new UserMessage(prompt))))
                .getResult()
                .getOutput()
                .getText();
    }

    String describeDocumentPage(byte[] imageBytes) throws Exception {
        if (!isVisionConfigured()) {
            throw new IllegalStateException("Groq vision is not configured");
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new IllegalArgumentException("Document image is empty");
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", visionModel);
        body.put("temperature", 0.1);
        body.put("max_completion_tokens", 1200);
        ArrayNode messages = body.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", DOCUMENT_VISUAL_SYSTEM_PROMPT);
        ObjectNode message = messages.addObject();
        message.put("role", "user");
        ArrayNode content = message.putArray("content");
        content.addObject()
                .put("type", "text")
        .put("text", "Describe the useful visual content in this document image.");
        content.addObject()
                .put("type", "image_url")
                .putObject("image_url")
                .put("url", "data:image/jpeg;base64,"
                        + Base64.getEncoder().encodeToString(imageBytes));

        String description = sendVisionRequest(body, Duration.ofSeconds(visionTimeoutSeconds));
        if (description.isBlank()) {
            throw new IllegalStateException("Groq returned an empty visual description");
        }
        return description;
    }

    String extractDocumentText(byte[] imageBytes) throws Exception {
        if (!isVisionConfigured()) {
            throw new IllegalStateException("Groq vision is not configured for OCR");
        }
        if (imageBytes == null || imageBytes.length == 0) {
            throw new IllegalArgumentException("Document image is empty");
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", visionModel);
        body.put("temperature", 0);
        body.put("max_completion_tokens", 4000);
        ArrayNode messages = body.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", """
                        Transcribe all readable text visible in this document image, preserving
                        paragraph order, headings, lists, and table structure where practical.
                        Do not summarize, interpret, or add content. Mark unreadable text only
                        when necessary. Return plain text without surrounding commentary.
                        """);
        ObjectNode message = messages.addObject();
        message.put("role", "user");
        ArrayNode content = message.putArray("content");
        content.addObject().put("type", "text")
                .put("text", "Transcribe the readable text in this document image.");
        content.addObject()
                .put("type", "image_url")
                .putObject("image_url")
                .put("url", "data:image/jpeg;base64,"
                        + Base64.getEncoder().encodeToString(imageBytes));

        return sendVisionRequest(body, Duration.ofSeconds(visionTimeoutSeconds));
    }

    public String answerWithImages(String prompt, List<String> imageUrls) throws Exception {
        if (!isTextConfigured()) {
            throw new IllegalStateException("Groq API key is not configured");
        }
        if (imageUrls == null || imageUrls.isEmpty()) {
            return answer(prompt);
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", visionModel);
        body.put("temperature", 0.2);
        body.put("max_tokens", 2048);
        ArrayNode messages = body.putArray("messages");
        messages.addObject()
                .put("role", "system")
                .put("content", ACADEMIC_SYSTEM_PROMPT);
        ObjectNode message = messages.addObject();
        message.put("role", "user");
        ArrayNode content = message.putArray("content");
        content.addObject().put("type", "text").put("text", prompt);
        int count = 0;
        for (String imageUrl : imageUrls) {
            if (count++ >= 3) {
                break;
            }
            if (!isAllowedImageUrl(imageUrl)) {
                throw new IllegalArgumentException(
                        "Image URLs must be valid HTTPS or HTTP URLs");
            }
            ObjectNode image = content.addObject();
            image.put("type", "image_url");
            image.putObject("image_url").put("url", imageUrl);
        }

        return sendVisionRequest(body, Duration.ofSeconds(90));
    }

    private String sendVisionRequest(ObjectNode body, Duration timeout) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(groqBaseUrl + "/chat/completions"))
                .timeout(timeout)
                .header("Authorization", "Bearer " + groqApiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> response = httpClient.send(
                request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "Groq vision request failed with HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new IllegalStateException("Groq returned no answer");
        }
        return choices.get(0).path("message").path("content").asText("").trim();
    }

    private boolean isAllowedImageUrl(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(value.trim());
            return ("https".equalsIgnoreCase(uri.getScheme())
                    || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null
                    && !uri.getHost().equalsIgnoreCase("localhost")
                    && !uri.getHost().startsWith("127.");
        } catch (Exception exception) {
            return false;
        }
    }
}
