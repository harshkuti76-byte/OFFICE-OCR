package com.officeocr.service;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.repository.SessionRepository;
import org.springframework.stereotype.Service;

@Service
public class ProcessingCleanupService {

    private final SessionRepository sessionRepository;
    private final ProcessingSessionService sessionService;
    private final DocumentStorageService storageService;

    public ProcessingCleanupService(
            SessionRepository sessionRepository,
            ProcessingSessionService sessionService,
            DocumentStorageService storageService
    ) {
        this.sessionRepository = sessionRepository;
        this.sessionService = sessionService;
        this.storageService = storageService;
    }

    public void deleteSession(String sessionId, String token) {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        storageService.deleteSessionDirectory(session.getSessionId());
        sessionRepository.deleteById(session.getSessionId());
    }
}

