package com.campusgpt.backend.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.util.unit.DataSize;
import org.springframework.web.server.ResponseStatusException;

import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.entity.Subject;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;

class DocumentServiceTest {

    @TempDir
    Path storageDirectory;

    private DocumentService documentService;
    private DocumentRepository documentRepository;
    private UserRepository userRepository;
    private SubjectRepository subjectRepository;
    private ApplicationEventPublisher eventPublisher;
    private QdrantVectorStoreService qdrantVectorStoreService;
    private DocumentStorageService documentStorageService;

    @BeforeEach
    void setUp() {
        documentRepository = Mockito.mock(DocumentRepository.class);
        userRepository = Mockito.mock(UserRepository.class);
        subjectRepository = Mockito.mock(SubjectRepository.class);
        eventPublisher = Mockito.mock(ApplicationEventPublisher.class);
        qdrantVectorStoreService = Mockito.mock(QdrantVectorStoreService.class);
        documentStorageService = Mockito.mock(DocumentStorageService.class);
        documentService = new DocumentService(
                documentRepository,
                userRepository,
                subjectRepository,
                eventPublisher,
                qdrantVectorStoreService,
                documentStorageService,
                DataSize.ofMegabytes(1),
                DataSize.ofMegabytes(2),
                100,
                DataSize.ofMegabytes(1),
                100,
                10_000_000,
                2048);
    }

    @Test
    void cannotRetrieveAnotherUsersDocument() {
        User owner = new User();
        owner.setId(3L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(documentRepository.findByIdAndOwner_Id(44L, 3L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> documentService.get("owner@example.com", 44L));
    }

    @Test
    void listBySubjectChecksOwnershipAndUsesSubjectScopedRepositoryQuery() {
        User owner = new User();
        owner.setId(3L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(subjectRepository.findByIdAndOwner_Id(8L, 3L))
                .thenReturn(Optional.of(new Subject()));
        when(documentRepository.findAllByOwner_IdAndSubject_IdOrderByUploadedAtDesc(3L, 8L))
                .thenReturn(List.of());

        assertEquals(List.of(), documentService.list("owner@example.com", 8L));
        verify(documentRepository).findAllByOwner_IdAndSubject_IdOrderByUploadedAtDesc(3L, 8L);
    }

    @Test
    void listBySubjectRejectsSubjectsOwnedByAnotherUser() {
        User owner = new User();
        owner.setId(3L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(subjectRepository.findByIdAndOwner_Id(8L, 3L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> documentService.list("owner@example.com", 8L));
    }

    @Test
    void uploadRejectsFilesWithoutPdfSignature() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "not-a-pdf.pdf", "application/pdf", "plain text".getBytes());

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> documentService.upload("owner@example.com", 1L, file));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
    }

    @Test
    void uploadRejectsFilesAboveSizeLimit() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "large.pdf", "application/pdf", new byte[1024 * 1024 + 1]);

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> documentService.upload("owner@example.com", 1L, file));

        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, exception.getStatusCode());
    }
}
