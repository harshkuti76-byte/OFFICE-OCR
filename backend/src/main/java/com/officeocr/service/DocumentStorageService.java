package com.officeocr.service;

import com.officeocr.config.AppProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

@Service
public class DocumentStorageService {

    private final Path storageRoot;

    public DocumentStorageService(AppProperties properties) {
        this.storageRoot = Paths.get(properties.storageDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.storageRoot.resolve("documents"));
            Files.createDirectories(this.storageRoot.resolve("exports"));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to initialize storage directory", ex);
        }
    }

    public Path getSessionDocumentsDir(String sessionId) {
        Path dir = storageRoot.resolve("documents").resolve(sessionId).normalize();
        if (!dir.startsWith(storageRoot)) {
            throw new IllegalArgumentException("Invalid session path");
        }
        try {
            Files.createDirectories(dir);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to create session storage directory", ex);
        }
        return dir;
    }

    public Path storeFile(String sessionId, String storedFilename, byte[] data) {
        Path docsDir = getSessionDocumentsDir(sessionId);
        Path target = docsDir.resolve(storedFilename).normalize();
        if (!target.startsWith(docsDir)) {
            throw new IllegalArgumentException("Path traversal detected");
        }
        try {
            Files.write(target, data);
            return target;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to store uploaded document", ex);
        }
    }

    public byte[] readFile(String sessionId, String storedFilename) {
        Path docsDir = getSessionDocumentsDir(sessionId);
        Path target = docsDir.resolve(storedFilename).normalize();
        if (!target.startsWith(docsDir)) {
            throw new IllegalArgumentException("Path traversal detected");
        }
        try {
            return Files.readAllBytes(target);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read stored document", ex);
        }
    }

    public void deleteFile(String sessionId, String storedFilename) {
        Path docsDir = getSessionDocumentsDir(sessionId);
        Path target = docsDir.resolve(storedFilename).normalize();
        if (!target.startsWith(docsDir)) {
            throw new IllegalArgumentException("Path traversal detected");
        }
        try {
            Files.deleteIfExists(target);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to delete document", ex);
        }
    }

    public void deleteSessionDirectory(String sessionId) {
        Path sessionDir = storageRoot.resolve("documents").resolve(sessionId).normalize();
        if (!sessionDir.startsWith(storageRoot) || !Files.exists(sessionDir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(sessionDir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    public String sanitizeFilename(String rawName) {
        if (rawName == null || rawName.isBlank()) return "document";
        String base = rawName.replace('\\', '/');
        int idx = base.lastIndexOf('/');
        if (idx >= 0) base = base.substring(idx + 1);
        String cleaned = base.replaceAll("[^A-Za-z0-9._ -]+", "_").trim();
        return cleaned.isEmpty() ? "document" : cleaned;
    }
}

