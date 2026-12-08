package com.campusgpt.backend.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import com.campusgpt.backend.dto.MessageRequest;
import com.campusgpt.backend.dto.MessageResponse;
import com.campusgpt.backend.service.MessageService;
import com.campusgpt.backend.service.AiChatService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/chats/{chatId}/messages")
@Validated
public class MessageController {

    private final MessageService messageService;
    private final AiChatService aiChatService;

    public MessageController(MessageService messageService, AiChatService aiChatService) {
        this.messageService = messageService;
        this.aiChatService = aiChatService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse save(
            Authentication authentication,
            @PathVariable @Positive Long chatId,
            @Valid @RequestBody MessageRequest request) {
        AiChatService.DocumentSelection selection = aiChatService.validateDocumentSelection(
                authentication.getName(), request.subjectId(), request.documentIds());
        MessageResponse saved = messageService.save(
                authentication.getName(), chatId, request);
        aiChatService.answerAndSave(
                authentication.getName(),
                chatId,
                request.content(),
                request.imageUrls(),
                selection);
        return saved;
    }

    @GetMapping
    public List<MessageResponse> history(Authentication authentication, @PathVariable @Positive Long chatId) {
        return messageService.history(authentication.getName(), chatId);
    }
}
