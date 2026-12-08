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
import com.campusgpt.backend.repository.UserRepository;

class ChatServiceTest {

    private ChatService chatService;
    private ChatRepository chatRepository;
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        chatRepository = Mockito.mock(ChatRepository.class);
        userRepository = Mockito.mock(UserRepository.class);
        chatService = new ChatService(chatRepository, userRepository);
    }

    @Test
    void cannotRetrieveAnotherUsersChat() {
        User owner = new User();
        owner.setId(8L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(chatRepository.findByIdAndOwner_Id(27L, 8L)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class, () -> chatService.get("owner@example.com", 27L));
    }
}
