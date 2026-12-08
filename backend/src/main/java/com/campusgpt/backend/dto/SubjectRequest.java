package com.campusgpt.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SubjectRequest(
        @NotBlank @Size(max = 120) String name,
        @Size(max = 1000) String description
) {
}
