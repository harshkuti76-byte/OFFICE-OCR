package com.officeocr.service;

import com.officeocr.config.AppProperties;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.UploadedDocument;
import com.officeocr.guarantor.GuarantorFieldRegistryService;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import com.officeocr.repository.SessionRepository;

@Service
public class ProcessingSessionService {

    private static final Pattern UUID_RE = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    );
    private static final SecureRandom RNG = new SecureRandom();

    private final SessionRepository sessionRepository;
    private final FieldRegistryService fieldRegistryService;
    private final GuarantorFieldRegistryService guarantorRegistryService;
    private final DocumentStorageService storageService;
    private final DuplicateDetectionService duplicateService;
    private final int maxFilesPerSession;

    public ProcessingSessionService(
            SessionRepository sessionRepository,
            FieldRegistryService fieldRegistryService,
            GuarantorFieldRegistryService guarantorRegistryService,
            DocumentStorageService storageService,
            DuplicateDetectionService duplicateService,
            AppProperties properties
    ) {
        this.sessionRepository = sessionRepository;
        this.fieldRegistryService = fieldRegistryService;
        this.guarantorRegistryService = guarantorRegistryService;
        this.storageService = storageService;
        this.duplicateService = duplicateService;
        this.maxFilesPerSession = properties.maxFilesPerSession();
    }

    public record CreatedSession(ProcessingSession session, String accessToken) {}

    public CreatedSession createSession() {
        String sessionId = UUID.randomUUID().toString();
        byte[] rawToken = new byte[24];
        RNG.nextBytes(rawToken);
        String accessToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rawToken);
        String tokenHash = duplicateService.sha256String(accessToken);

        ProcessingSession session = new ProcessingSession(sessionId, tokenHash, Instant.now().toString());
        for (var def : fieldRegistryService.getAllFields()) {
            int phase = def.processingPhase() != null ? def.processingPhase() : (def.enabled() ? 4 : 0);
            String strat = def.extractionStrategy() != null ? def.extractionStrategy() : (def.enabled() ? "DIRECT" : "DISABLED");
            session.getFields().put(
                    def.fieldCode(),
                    new ExtractedField(def.rowNumber(), def.fieldCode(), def.description(), def.entityType(), def.enabled(), phase, strat)
            );
        }
        for (int g = 1; g <= 3; g++) {
            var targetMap = session.getGuarantorFields(g);
            for (var def : guarantorRegistryService.getFieldsForGuarantor(g)) {
                int phase = def.processingPhase() != null ? def.processingPhase() : 4;
                String strat = def.extractionStrategy() != null ? def.extractionStrategy() : "DIRECT";
                ExtractedField gf = new ExtractedField(
                        def.rowNumber(), def.fieldCode(), def.description(), def.entityType(), true, phase, strat
                );
                gf.setStatus("MISSING");
                gf.setValidationStatus("MISSING");
                gf.setEmployeeVerificationStatus("PENDING_REVIEW");
                targetMap.put(def.fieldCode(), gf);
            }
        }
        storageService.getSessionDocumentsDir(sessionId);
        sessionRepository.save(session);
        return new CreatedSession(session, accessToken);
    }

    public ProcessingSession authorize(String sessionId, String providedToken) {
        if (sessionId == null || !UUID_RE.matcher(sessionId).matches()) {
            throw new IllegalArgumentException("Invalid session ID format");
        }
        if (providedToken == null || providedToken.isBlank()) {
            throw new SecurityException("Missing X-Session-Token header");
        }
        ProcessingSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new IllegalStateException("Processing session not found"));

        String providedHash = duplicateService.sha256String(providedToken);
        if (!MessageDigest.isEqual(providedHash.getBytes(), session.getTokenHash().getBytes())) {
            throw new SecurityException("Invalid session access token");
        }
        return session;
    }

    public void save(ProcessingSession session) {
        if (session != null) {
            sessionRepository.save(session);
        }
    }

    public int getMaxFilesPerSession() {
        return maxFilesPerSession;
    }

    public UploadedDocument findDocument(ProcessingSession session, String documentId) {
        return session.getDocuments().stream()
                .filter(d -> documentId.equals(d.getDocumentId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Document not found in session"));
    }
}

