package com.campusgpt.backend.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class StoredDocumentFile implements AutoCloseable {
    private final Path path;
    private final boolean temporary;

    StoredDocumentFile(Path path, boolean temporary) {
        this.path = path;
        this.temporary = temporary;
    }

    public Path path() {
        return path;
    }

    @Override
    public void close() throws IOException {
        if (temporary) {
            Files.deleteIfExists(path);
        }
    }
}
