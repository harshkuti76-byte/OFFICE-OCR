package com.officeocr.repository;

import com.officeocr.entity.ProcessingSession;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Repository;

@Repository
public class SessionRepository {

    private final Map<String, ProcessingSession> sessions = new ConcurrentHashMap<>();

    public void save(ProcessingSession session) {
        sessions.put(session.getSessionId(), session);
    }

    public Optional<ProcessingSession> findById(String sessionId) {
        return Optional.ofNullable(sessions.get(sessionId));
    }

    public void deleteById(String sessionId) {
        sessions.remove(sessionId);
    }
}

