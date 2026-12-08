package com.campusgpt.backend.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import com.campusgpt.backend.dto.ChatRequest;
import com.campusgpt.backend.dto.ChatResponse;
import com.campusgpt.backend.service.ChatService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/chats")
@Validated
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ChatResponse create(Authentication authentication, @Valid @RequestBody ChatRequest request) {
        return chatService.create(authentication.getName(), request);
    }

    @GetMapping
    public List<ChatResponse> list(Authentication authentication) {
        return chatService.list(authentication.getName());
    }

    @GetMapping("/{id}")
    public ChatResponse get(Authentication authentication, @PathVariable @Positive Long id) {
        return chatService.get(authentication.getName(), id);
    }

    @PatchMapping("/{id}")
    public ChatResponse rename(Authentication authentication, @PathVariable @Positive Long id,
            @Valid @RequestBody ChatRequest request) {
        return chatService.rename(authentication.getName(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable @Positive Long id) {
        chatService.delete(authentication.getName(), id);
    }
}
