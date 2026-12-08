package com.campusgpt.backend.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;
import com.campusgpt.backend.repository.DocumentRepository;

class SubjectServiceTest {

    private SubjectRepository subjectRepository;
    private UserRepository userRepository;
    private SubjectService subjectService;

    @BeforeEach
    void setUp() {
        subjectRepository = Mockito.mock(SubjectRepository.class);
        userRepository = Mockito.mock(UserRepository.class);
        subjectService = new SubjectService(subjectRepository, userRepository, Mockito.mock(DocumentRepository.class));
    }

    @Test
    void cannotRetrieveAnotherUsersSubject() {
        User owner = new User();
        owner.setId(7L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(subjectRepository.findByIdAndOwner_Id(99L, 7L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> subjectService.get("owner@example.com", 99L));
    }
}
