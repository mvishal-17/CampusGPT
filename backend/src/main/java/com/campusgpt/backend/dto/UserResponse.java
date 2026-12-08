package com.campusgpt.backend.dto;

public record UserResponse(
        Long id,
        String name,
        String email
) {}