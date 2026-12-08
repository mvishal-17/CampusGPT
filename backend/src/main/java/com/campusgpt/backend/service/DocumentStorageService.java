package com.campusgpt.backend.service;

import java.io.IOException;
import java.nio.file.Path;

import org.springframework.core.io.Resource;

public interface DocumentStorageService {
    void store(String storageKey, Path source) throws IOException;

    Resource getResource(String storageKey) throws IOException;

    StoredDocumentFile openForProcessing(String storageKey) throws IOException;

    void delete(String storageKey) throws IOException;
}
