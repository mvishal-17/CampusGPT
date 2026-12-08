package com.campusgpt.backend.dto;

import java.time.LocalDateTime;

public record AccountDetailsResponse(
        Long id,
        String name,
        String email,
        LocalDateTime createdAt
) {
}
