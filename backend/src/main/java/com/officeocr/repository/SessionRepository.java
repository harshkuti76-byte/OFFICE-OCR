package com.officeocr.repository;

import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.officeocr.config.AppProperties;
import com.officeocr.entity.ProcessingSession;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

@Repository
public class SessionRepository {

    private static final Logger log = LoggerFactory.getLogger(SessionRepository.class);
    private final Map<String, ProcessingSession> sessions = new ConcurrentHashMap<>();
    private final Path persistenceDir;
    private final ObjectMapper mapper;

    @Autowired
    public SessionRepository(AppProperties properties) {
        this(Path.of(properties != null && properties.storageDir() != null ? properties.storageDir() : "../storage").resolve("sessions"));
    }

    public SessionRepository() {
        this((Path) null);
    }

    public SessionRepository(Path persistenceDir) {
        this.persistenceDir = persistenceDir;
        this.mapper = new ObjectMapper();
        this.mapper.registerModule(new JavaTimeModule());
        this.mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.mapper.configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false);
        this.mapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);
        if (this.persistenceDir != null) {
            try {
                Files.createDirectories(this.persistenceDir);
            } catch (Exception ex) {
                log.warn("Could not initialize session persistence directory: {}", ex.getMessage());
            }
        }
    }

    public void save(ProcessingSession session) {
        if (session == null || session.getSessionId() == null) return;
        sessions.put(session.getSessionId(), session);
        persistToDisk(session);
    }

    public Optional<ProcessingSession> findById(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return Optional.empty();
        ProcessingSession cached = sessions.get(sessionId);
        if (cached != null) return Optional.of(cached);
        ProcessingSession loaded = loadFromDisk(sessionId);
        if (loaded != null) {
            sessions.put(sessionId, loaded);
            return Optional.of(loaded);
        }
        return Optional.empty();
    }

    public void deleteById(String sessionId) {
        sessions.remove(sessionId);
        if (persistenceDir != null && sessionId != null && sessionId.matches("[a-zA-Z0-9\\-]+")) {
            try {
                Files.deleteIfExists(persistenceDir.resolve(sessionId + ".json"));
            } catch (Exception ignored) {}
        }
    }

    private void persistToDisk(ProcessingSession session) {
        if (persistenceDir == null) return;
        String sid = session.getSessionId();
        if (sid == null || !sid.matches("[a-zA-Z0-9\\-]+")) return;
        try {
            Files.createDirectories(persistenceDir);
            Path target = persistenceDir.resolve(sid + ".json");
            Path tmp = persistenceDir.resolve(sid + ".json.tmp");
            mapper.writeValue(tmp.toFile(), session);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            log.warn("Failed to persist session {} to disk: {}", sid, ex.getMessage());
        }
    }

    private ProcessingSession loadFromDisk(String sessionId) {
        if (persistenceDir == null || !sessionId.matches("[a-zA-Z0-9\\-]+")) return null;
        Path file = persistenceDir.resolve(sessionId + ".json");
        if (!Files.isRegularFile(file)) return null;
        try {
            return mapper.readValue(file.toFile(), ProcessingSession.class);
        } catch (Exception ex) {
            log.warn("Failed to restore session {} from disk: {}", sessionId, ex.getMessage());
            return null;
        }
    }
}

