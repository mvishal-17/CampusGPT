package com.campusgpt.backend.service;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.campusgpt.backend.dto.ChatRequest;
import com.campusgpt.backend.dto.ChatResponse;
import com.campusgpt.backend.entity.Chat;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.ChatRepository;
import com.campusgpt.backend.repository.UserRepository;

@Service
public class ChatService {

    private final ChatRepository chatRepository;
    private final UserRepository userRepository;

    public ChatService(ChatRepository chatRepository, UserRepository userRepository) {
        this.chatRepository = chatRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public ChatResponse create(String email, ChatRequest request) {
        Chat chat = new Chat();
        chat.setOwner(findUser(email));
        chat.setTitle(request.title().trim());
        return toResponse(chatRepository.save(chat));
    }

    @Transactional(readOnly = true)
    public List<ChatResponse> list(String email) {
        Long ownerId = findUser(email).getId();
        return chatRepository.findAllByOwner_IdOrderByUpdatedAtDesc(ownerId)
                .stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public ChatResponse get(String email, Long id) {
        return toResponse(findChat(email, id));
    }

    @Transactional
    public ChatResponse rename(String email, Long id, ChatRequest request) {
        Chat chat = findChat(email, id);
        chat.setTitle(request.title().trim());
        return toResponse(chatRepository.save(chat));
    }

    @Transactional
    public void delete(String email, Long id) {
        chatRepository.delete(findChat(email, id));
    }

    private User findUser(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    }

    private Chat findChat(String email, Long id) {
        Long ownerId = findUser(email).getId();
        return chatRepository.findByIdAndOwner_Id(id, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
    }

    private ChatResponse toResponse(Chat chat) {
        return new ChatResponse(chat.getId(), chat.getTitle(), chat.getCreatedAt(), chat.getUpdatedAt());
    }
}
