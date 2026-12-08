package com.campusgpt.backend.dto;

import java.time.LocalDateTime;

public record SubjectResponse(
        Long id,
        String name,
        String description,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
}
