package com.campusgpt.backend.service;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.campusgpt.backend.dto.MessageResponse;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;

@Service
public class AiChatService {

    private static final Logger logger = LoggerFactory.getLogger(AiChatService.class);
    private static final List<String> DOCUMENT_ONLY_REQUESTS = List.of(
            "answer only using the uploaded pdf",
            "answer only using uploaded pdf",
            "answer only using the uploaded document",
            "answer only using uploaded document",
            "only use uploaded pdf",
            "answer only from uploaded pdf",
            "only use uploaded document",
            "answer only from uploaded document",
            "only use uploaded notes",
            "answer only from uploaded notes",
            "answer only from my notes",
            "strictly follow my notes",
            "strictly follow the notes",
            "strictly use my notes",
            "do not use external knowledge",
            "dont use external knowledge",
            "do not use outside knowledge",
            "dont use outside knowledge",
            "do not use general knowledge",
            "dont use general knowledge");

    private final MessageService messageService;
    private final UserRepository userRepository;
    private final DocumentRepository documentRepository;
    private final SubjectRepository subjectRepository;
    private final OllamaEmbeddingService ollamaEmbeddingService;
    private final QdrantVectorStoreService qdrantVectorStoreService;
    private final GroqChatService groqChatService;

    public AiChatService(
            MessageService messageService,
            UserRepository userRepository,
            DocumentRepository documentRepository,
            SubjectRepository subjectRepository,
            OllamaEmbeddingService ollamaEmbeddingService,
            QdrantVectorStoreService qdrantVectorStoreService,
            GroqChatService groqChatService) {
        this.messageService = messageService;
        this.userRepository = userRepository;
        this.documentRepository = documentRepository;
        this.subjectRepository = subjectRepository;
        this.ollamaEmbeddingService = ollamaEmbeddingService;
        this.qdrantVectorStoreService = qdrantVectorStoreService;
        this.groqChatService = groqChatService;
    }

    @Transactional(readOnly = true)
    public DocumentSelection validateDocumentSelection(
            String email, Long subjectId, List<Long> requestedDocumentIds) {
        User owner = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        List<Long> documentIds = requestedDocumentIds == null
                ? List.of()
                : requestedDocumentIds;

        if (new LinkedHashSet<>(documentIds).size() != documentIds.size()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Duplicate document IDs are not allowed");
        }

        if (subjectId != null) {
            subjectRepository.findByIdAndOwner_Id(subjectId, owner.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Subject not found"));
        }

        if (!documentIds.isEmpty()) {
            if (subjectId == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "A subject is required when documents are selected");
            }
            int matchingDocuments = documentRepository
                    .findAllByIdInAndOwner_IdAndSubject_Id(
                            documentIds, owner.getId(), subjectId)
                    .size();
            if (matchingDocuments != documentIds.size()) {
                throw new ResourceNotFoundException("One or more selected documents were not found");
            }
        }

        return new DocumentSelection(subjectId, documentIds);
    }

    public void answerAndSave(
            String email,
            Long chatId,
            String question,
            List<String> imageUrls,
            DocumentSelection selection) {
        User owner = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        boolean documentOnly = isDocumentOnlyMode(question);
        List<QdrantVectorStoreService.RetrievedPassage> passages;
        boolean retrievalFailed = false;
        try {
            passages = qdrantVectorStoreService.search(
                    owner.getId(),
                    question,
                    6,
                    ollamaEmbeddingService,
                    selection.subjectId(),
                    selection.documentIds());
        } catch (RuntimeException exception) {
            logger.error("Document retrieval failed for chatId={} ownerId={}",
                    chatId, owner.getId(), exception);
            passages = List.of();
            retrievalFailed = true;
            if (documentOnly) {
                messageService.saveAssistantMessage(
                        email,
                        chatId,
                        "I couldn't search your uploaded documents, so I can't answer in "
                                + "document-only mode. Please try again later.");
                return;
            }
        }

        if (documentOnly && passages.isEmpty()) {
            messageService.saveAssistantMessage(
                    email,
                    chatId,
                    "I couldn't find relevant information in your uploaded documents, "
                            + "so I can't answer in document-only mode.");
            return;
        }

        String passageText = passages.stream()
                .map(passage -> "[Source: " + passage.fileName()
                        + ", " + passageReference(passage) + "]\n" + passage.text())
                .collect(Collectors.joining("\n\n"));

        String formatInstruction = academicFormatInstruction(question);
        String sourceModeInstruction = documentOnly
                ? "Source mode: document-only. Do not use general knowledge."
                : "Source mode: document-first with general-knowledge fallback.";
        String retrievalStatusInstruction = retrievalFailed
                ? "Document retrieval failed; no passages could be checked. Do not claim that "
                        + "the documents lack the answer. State that they could not be searched."
                : passages.isEmpty()
                        ? "Document retrieval completed with no relevant passages."
                        : "Document retrieval completed; use the relevant passages below.";
        String prompt = """
                %s
                %s

                Question:
                %s

                %s

                Retrieved document passages:
                %s
                """.formatted(sourceModeInstruction, formatInstruction, question,
                retrievalStatusInstruction,
                passageText.isBlank() ? "(No relevant processed passages found.)" : passageText);

        logger.info(
                "Sending chatId={} to Groq with retrievedContext={}, passageCount={}, "
                        + "contextCharacters={}, retrievalFailed={}, documentOnly={}, "
                        + "subjectFilter={}, documentFilterCount={}",
                chatId, !passageText.isBlank(), passages.size(), passageText.length(),
                retrievalFailed, documentOnly, selection.subjectId(),
                selection.documentIds().size());
        try {
            String answer = groqChatService.answerWithImages(prompt, imageUrls);
            if (answer == null || answer.isBlank()) {
                throw new IllegalStateException("The AI model returned an empty answer");
            }
            messageService.saveAssistantMessage(email, chatId, answer.trim());
        } catch (IllegalStateException exception) {
            messageService.saveAssistantMessage(
                    email,
                    chatId,
                    "AI response unavailable: " + safeProviderMessage(exception.getMessage()));
        } catch (IllegalArgumentException exception) {
            messageService.saveAssistantMessage(
                    email,
                    chatId,
                    "AI response unavailable: " + exception.getMessage());
        } catch (Exception exception) {
            messageService.saveAssistantMessage(
                    email,
                    chatId,
                    "AI response unavailable: the model or provider request failed.");
        }
    }

    private boolean isDocumentOnlyMode(String question) {
        String normalizedQuestion = question.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        return DOCUMENT_ONLY_REQUESTS.stream().anyMatch(normalizedQuestion::contains);
    }

    private String academicFormatInstruction(String question) {
        String lower = question.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\b15\\s*marks?.*")) {
            return "Format this as a 15-mark answer: provide a brief introduction, comprehensive well-organized sections, relevant supported examples, and a concise conclusion.";
        }
        if (lower.matches(".*\\b10\\s*marks?.*")) {
            return "Format this as a 10-mark answer: give a brief introduction, use clear sections for a detailed explanation, and finish with a concise conclusion. Include relevant examples from the passages without repetition.";
        }
        if (lower.matches(".*\\b5\\s*marks?.*")) {
            return "Format this as a 5-mark answer: provide a concise explanation with a few well-developed points and relevant passage-supported examples.";
        }
        if (lower.matches(".*\\b2\\s*marks?.*")) {
            return "Format this as a 2-mark answer: give a direct, concise response in 2 to 4 brief bullet points.";
        }
        return "Use a clear academic structure unless the question requests a conversational response.";
    }

    private String safeProviderMessage(String message) {
        if (message == null || message.isBlank()) {
            return "the AI provider is unavailable.";
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }

    private String passageReference(QdrantVectorStoreService.RetrievedPassage passage) {
        String type = passage.referenceType();
        String label = passage.referenceLabel();
        if (type == null || type.isBlank()) {
            type = "page";
        }
        if (label == null || label.isBlank()) {
            label = Integer.toString(passage.pageNumber());
        }
        return "page".equalsIgnoreCase(type) ? "page " + label : type + " " + label;
    }

    public record DocumentSelection(Long subjectId, List<Long> documentIds) {
        public DocumentSelection {
            documentIds = List.copyOf(documentIds);
        }
    }
}
