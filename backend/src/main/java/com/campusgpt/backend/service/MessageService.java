package com.campusgpt.backend.service;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.campusgpt.backend.dto.MessageRequest;
import com.campusgpt.backend.dto.MessageResponse;
import com.campusgpt.backend.entity.Chat;
import com.campusgpt.backend.entity.Message;
import com.campusgpt.backend.entity.MessageRole;
import com.campusgpt.backend.exception.ResourceNotFoundException;
import com.campusgpt.backend.repository.ChatRepository;
import com.campusgpt.backend.repository.MessageRepository;
import com.campusgpt.backend.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MessageService {

    private final MessageRepository messageRepository;
    private final ChatRepository chatRepository;
    private final UserRepository userRepository;

    public MessageService(
            MessageRepository messageRepository, ChatRepository chatRepository, UserRepository userRepository) {
        this.messageRepository = messageRepository;
        this.chatRepository = chatRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public MessageResponse save(String email, Long chatId, MessageRequest request) {
        return save(email, chatId, MessageRole.USER, request.content());
    }

    @Transactional
    public MessageResponse saveAssistantMessage(String email, Long chatId, String content) {
        return save(email, chatId, MessageRole.ASSISTANT, content);
    }

    private MessageResponse save(String email, Long chatId, MessageRole role, String content) {
        if (content == null || content.isBlank() || content.length() > 12000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message content is invalid");
        }
        Long ownerId = findOwnerId(email);
        Chat chat = findChat(chatId, ownerId);

        Message message = new Message();
        message.setChat(chat);
        message.setRole(role);
        message.setContent(content.trim());
        Message saved = messageRepository.save(message);
        chat.setUpdatedAt(LocalDateTime.now());
        chatRepository.save(chat);
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<MessageResponse> history(String email, Long chatId) {
        Long ownerId = findOwnerId(email);
        findChat(chatId, ownerId);
        return messageRepository
                .findAllByChat_IdAndChat_Owner_IdOrderByCreatedAtAscIdAsc(chatId, ownerId)
                .stream().map(this::toResponse).toList();
    }

    private Long findOwnerId(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"))
                .getId();
    }

    private Chat findChat(Long chatId, Long ownerId) {
        return chatRepository.findByIdAndOwner_Id(chatId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("Chat not found"));
    }

    private MessageResponse toResponse(Message message) {
        return new MessageResponse(message.getId(), message.getChat().getId(),
                message.getRole(), message.getContent(), message.getCreatedAt());
    }
}
