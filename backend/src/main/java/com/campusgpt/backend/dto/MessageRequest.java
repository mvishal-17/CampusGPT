package com.campusgpt.backend.dto;

import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record MessageRequest(
        @NotBlank @Size(max = 12000) String content,
        @Size(max = 3) List<@Size(max = 2048) String> imageUrls,
        @Positive Long subjectId,
        @Size(max = 20) List<@NotNull @Positive Long> documentIds
) {
    public MessageRequest {
        imageUrls = imageUrls == null ? List.of() : imageUrls;
        documentIds = documentIds == null ? List.of() : documentIds;
    }

    public MessageRequest(String content) {
        this(content, List.of(), null, List.of());
    }

    public MessageRequest(String content, List<String> imageUrls) {
        this(content, imageUrls, null, List.of());
    }
}
