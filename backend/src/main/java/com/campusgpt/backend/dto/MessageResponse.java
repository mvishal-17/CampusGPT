package com.campusgpt.backend.dto;

import java.time.LocalDateTime;

import com.campusgpt.backend.entity.MessageRole;

public record MessageResponse(
        Long id,
        Long chatId,
        MessageRole role,
        String content,
        LocalDateTime createdAt
) {
}
