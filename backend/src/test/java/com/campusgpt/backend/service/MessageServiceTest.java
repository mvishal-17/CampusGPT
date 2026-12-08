package com.campusgpt.backend.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.ChatRepository;
import com.campusgpt.backend.repository.MessageRepository;
import com.campusgpt.backend.repository.UserRepository;

class MessageServiceTest {

    private MessageService messageService;
    private ChatRepository chatRepository;
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        chatRepository = Mockito.mock(ChatRepository.class);
        userRepository = Mockito.mock(UserRepository.class);
        messageService = new MessageService(Mockito.mock(MessageRepository.class), chatRepository, userRepository);
    }

    @Test
    void cannotReadHistoryForAnotherUsersChat() {
        User owner = new User();
        owner.setId(11L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(chatRepository.findByIdAndOwner_Id(72L, 11L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> messageService.history("owner@example.com", 72L));
    }
}
