package com.campusgpt.backend.controller;

import java.io.IOException;
import java.util.List;

import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.http.HttpStatus;

import com.campusgpt.backend.dto.DocumentResponse;
import com.campusgpt.backend.service.DocumentService;

import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/documents")
@Validated
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentResponse upload(
            Authentication authentication,
            @RequestParam @Positive Long subjectId,
            @RequestParam("file") MultipartFile file) throws IOException {
        return documentService.upload(authentication.getName(), subjectId, file);
    }

    @GetMapping
    public List<DocumentResponse> list(
            Authentication authentication,
            @RequestParam(required = false) @Positive Long subjectId) {
        return documentService.list(authentication.getName(), subjectId);
    }

    @GetMapping("/{id}")
    public DocumentResponse get(Authentication authentication, @PathVariable @Positive Long id) {
        return documentService.get(authentication.getName(), id);
    }

    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(Authentication authentication, @PathVariable @Positive Long id) {
        Resource file = documentService.download(authentication.getName(), id);
        DocumentResponse document = documentService.get(authentication.getName(), id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(document.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.fileName()).build().toString())
                .body(file);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(Authentication authentication, @PathVariable @Positive Long id) throws IOException {
        documentService.delete(authentication.getName(), id);
    }
}
