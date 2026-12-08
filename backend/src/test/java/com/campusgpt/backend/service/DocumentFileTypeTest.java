package com.campusgpt.backend.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class DocumentFileTypeTest {

    @Test
    void recognizesAllSupportedDocumentExtensions() {
        assertEquals(DocumentFileType.PDF, DocumentFileType.fromFileName("notes.PDF"));
        assertEquals(DocumentFileType.DOCX, DocumentFileType.fromFileName("notes.docx"));
        assertEquals(DocumentFileType.PPTX, DocumentFileType.fromFileName("slides.pptx"));
        assertEquals(DocumentFileType.XLSX, DocumentFileType.fromFileName("grades.xlsx"));
        assertEquals(DocumentFileType.TXT, DocumentFileType.fromFileName("notes.txt"));
        assertEquals(DocumentFileType.MARKDOWN, DocumentFileType.fromFileName("notes.md"));
        assertEquals(DocumentFileType.JPEG, DocumentFileType.fromFileName("photo.jpg"));
        assertEquals(DocumentFileType.JPEG, DocumentFileType.fromFileName("photo.jpeg"));
        assertEquals(DocumentFileType.PNG, DocumentFileType.fromFileName("diagram.png"));
    }

    @Test
    void rejectsUnsupportedExtensions() {
        assertNull(DocumentFileType.fromFileName("archive.zip"));
    }
}
