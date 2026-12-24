package com.officeocr.service;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.UploadedDocument;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentUploadService {

    private final ProcessingSessionService sessionService;
    private final DocumentValidationService validationService;
    private final DocumentStorageService storageService;
    private final DuplicateDetectionService duplicateService;

    public DocumentUploadService(
            ProcessingSessionService sessionService,
            DocumentValidationService validationService,
            DocumentStorageService storageService,
            DuplicateDetectionService duplicateService
    ) {
        this.sessionService = sessionService;
        this.validationService = validationService;
        this.storageService = storageService;
        this.duplicateService = duplicateService;
    }

    public record UploadResult(
            List<UploadedDocument> uploaded,
            List<UploadedDocument> duplicates,
            int totalDocuments
    ) {}

    public UploadResult upload(String sessionId, String token, List<MultipartFile> files) throws IOException {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("No files provided");
        }

        List<UploadedDocument> uploaded = new ArrayList<>();
        List<UploadedDocument> duplicates = new ArrayList<>();

        for (MultipartFile mf : files) {
            String safeName = storageService.sanitizeFilename(mf.getOriginalFilename());
            String ext = validationService.validateExtension(safeName);
            byte[] data = mf.getBytes();
            validationService.validateSize(data, safeName);
            validationService.validateSignature(ext, data, safeName);

            String sha256 = duplicateService.sha256Hex(data);
            var existing = duplicateService.findDuplicate(session, sha256);
            if (existing.isPresent()) {
                duplicates.add(existing.get());
                continue;
            }
            if (session.getDocuments().size() >= sessionService.getMaxFilesPerSession()) {
                throw new IllegalArgumentException("Maximum files per session reached");
            }

            String docId = UUID.randomUUID().toString();
            String storedName = docId + ext;
            storageService.storeFile(sessionId, storedName, data);

            UploadedDocument doc = new UploadedDocument(
                    docId,
                    sessionId,
                    safeName,
                    storedName,
                    validationService.getFileType(ext),
                    data.length,
                    sha256,
                    Instant.now().toString()
            );
            session.getDocuments().add(doc);
            uploaded.add(doc);
        }

        return new UploadResult(uploaded, duplicates, session.getDocuments().size());
    }

    public void deleteDocument(String sessionId, String token, String documentId) {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        UploadedDocument doc = sessionService.findDocument(session, documentId);
        storageService.deleteFile(sessionId, doc.getStoredFilename());
        session.getDocuments().remove(doc);
    }
}

