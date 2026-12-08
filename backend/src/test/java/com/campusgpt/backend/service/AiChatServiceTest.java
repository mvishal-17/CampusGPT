package com.campusgpt.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.campusgpt.backend.entity.Document;
import com.campusgpt.backend.entity.Subject;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;

class AiChatServiceTest {

    private MessageService messageService;
    private UserRepository userRepository;
    private DocumentRepository documentRepository;
    private SubjectRepository subjectRepository;
    private OllamaEmbeddingService embeddingService;
    private QdrantVectorStoreService vectorStoreService;
    private GroqChatService groqChatService;
    private AiChatService aiChatService;

    @BeforeEach
    void setUp() {
        messageService = mock(MessageService.class);
        userRepository = mock(UserRepository.class);
        documentRepository = mock(DocumentRepository.class);
        subjectRepository = mock(SubjectRepository.class);
        embeddingService = mock(OllamaEmbeddingService.class);
        vectorStoreService = mock(QdrantVectorStoreService.class);
        groqChatService = mock(GroqChatService.class);
        aiChatService = new AiChatService(
                messageService,
                userRepository,
                documentRepository,
                subjectRepository,
                embeddingService,
                vectorStoreService,
                groqChatService);
    }

    @Test
    void selectedDocumentsMustBelongToTheAuthenticatedUserAndSubject() {
        User owner = new User();
        owner.setId(7L);
        Subject subject = new Subject();
        Document document = new Document();
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(subjectRepository.findByIdAndOwner_Id(9L, 7L)).thenReturn(Optional.of(subject));
        when(documentRepository.findAllByIdInAndOwner_IdAndSubject_Id(
                List.of(42L), 7L, 9L)).thenReturn(List.of(document));

        AiChatService.DocumentSelection selection = aiChatService.validateDocumentSelection(
                "owner@example.com", 9L, List.of(42L));

        assertEquals(9L, selection.subjectId());
        assertEquals(List.of(42L), selection.documentIds());
    }

    @Test
    void rejectsSelectedDocumentsOutsideTheAuthenticatedSubject() {
        User owner = new User();
        owner.setId(7L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(subjectRepository.findByIdAndOwner_Id(9L, 7L)).thenReturn(Optional.of(new Subject()));
        when(documentRepository.findAllByIdInAndOwner_IdAndSubject_Id(
                List.of(42L), 7L, 9L)).thenReturn(List.of());

        assertThrows(ResourceNotFoundException.class, () -> aiChatService.validateDocumentSelection(
                "owner@example.com", 9L, List.of(42L)));
    }

    @Test
    void chatRetrievalReceivesOnlyTheSelectedDocumentIds() throws Exception {
        User owner = new User();
        owner.setId(7L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(vectorStoreService.search(
                eq(7L), eq("question"), eq(6), same(embeddingService),
                eq(9L), eq(List.of(42L)))).thenReturn(List.of());
        when(groqChatService.answerWithImages(anyString(), eq(List.of())))
                .thenReturn("answer");

        aiChatService.answerAndSave(
                "owner@example.com",
                11L,
                "question",
                List.of(),
                new AiChatService.DocumentSelection(9L, List.of(42L)));

        verify(vectorStoreService).search(
                eq(7L), eq("question"), eq(6), same(embeddingService),
                eq(9L), eq(List.of(42L)));
        verify(messageService).saveAssistantMessage("owner@example.com", 11L, "answer");
    }
}
