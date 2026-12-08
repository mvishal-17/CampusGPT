package com.campusgpt.backend.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import com.campusgpt.backend.exception.ResourceNotFoundException;

@Service
@ConditionalOnProperty(name = "app.documents.storage-provider", havingValue = "local", matchIfMissing = true)
public class LocalDocumentStorageService implements DocumentStorageService {

    private final Path storageRoot;

    public LocalDocumentStorageService(
            @Value("${app.documents.storage-dir:${user.home}/.campusgpt/documents}")
            String storageDirectory) {
        this.storageRoot = Path.of(storageDirectory).toAbsolutePath().normalize();
    }

    @Override
    public void store(String storageKey, Path source) throws IOException {
        Files.createDirectories(storageRoot);
        Path destination = resolveStoragePath(storageKey);
        Path stagedFile = Files.createTempFile(storageRoot, ".upload-", ".tmp");
        try {
            Files.copy(source, stagedFile, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(stagedFile, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(stagedFile, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(stagedFile);
        }
    }

    @Override
    public Resource getResource(String storageKey) {
        Path path = resolveStoragePath(storageKey);
        if (!Files.isRegularFile(path)) {
            throw new ResourceNotFoundException("Document file not found");
        }
        return new FileSystemResource(path);
    }

    @Override
    public StoredDocumentFile openForProcessing(String storageKey) throws IOException {
        Path path = resolveStoragePath(storageKey);
        if (!Files.isRegularFile(path)) {
            throw new IOException("Stored document is unavailable");
        }
        return new StoredDocumentFile(path, false);
    }

    @Override
    public void delete(String storageKey) throws IOException {
        Files.deleteIfExists(resolveStoragePath(storageKey));
    }

    private Path resolveStoragePath(String storageKey) {
        Path path = storageRoot.resolve(storageKey).normalize();
        if (!path.startsWith(storageRoot)) {
            throw new IllegalArgumentException("Invalid stored document path");
        }
        return path;
    }
}
