package com.campusgpt.backend.service;

import java.util.Arrays;
import java.util.Locale;

public enum DocumentFileType {
    PDF(".pdf", "application/pdf"),
    DOCX(".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    PPTX(".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    XLSX(".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    TXT(".txt", "text/plain"),
    MARKDOWN(".md", "text/markdown"),
    JPEG(".jpg", "image/jpeg"),
    PNG(".png", "image/png");

    private final String extension;
    private final String contentType;

    DocumentFileType(String extension, String contentType) {
        this.extension = extension;
        this.contentType = contentType;
    }

    public String extension() {
        return extension;
    }

    public String contentType() {
        return contentType;
    }

    public String label() {
        return name();
    }

    public static DocumentFileType fromFileName(String fileName) {
        if (fileName == null) {
            return null;
        }
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (lowerName.endsWith(".jpeg")) {
            return JPEG;
        }
        return Arrays.stream(values())
                .filter(type -> lowerName.endsWith(type.extension))
                .findFirst()
                .orElse(null);
    }
}
