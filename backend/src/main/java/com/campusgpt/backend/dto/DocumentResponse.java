package com.campusgpt.backend.dto;

import java.time.LocalDateTime;
import com.campusgpt.backend.entity.DocumentProcessingStatus;

public record DocumentResponse(
        Long id,
        Long subjectId,
        String subjectName,
        String fileName,
        String contentType,
        long sizeBytes,
        LocalDateTime uploadedAt,
        DocumentProcessingStatus processingStatus,
        Integer pageCount,
        String processingError,
        LocalDateTime processedAt
) {
    public DocumentResponse(
            Long id,
            Long subjectId,
            String subjectName,
            String fileName,
            String contentType,
            long sizeBytes,
            LocalDateTime uploadedAt) {
        this(id, subjectId, subjectName, fileName, contentType, sizeBytes,
                uploadedAt, DocumentProcessingStatus.PENDING, null, null, null);
    }
}
