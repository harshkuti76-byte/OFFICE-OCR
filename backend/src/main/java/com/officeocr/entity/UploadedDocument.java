package com.officeocr.entity;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class UploadedDocument {
    private final String documentId;
    private final String sessionId;
    private final String originalFilename;
    private final String storedFilename;
    private final String fileType;
    private final long fileSize;
    private final String sha256;
    private final String uploadedAt;
    private String status = "UPLOADED";
    private String documentType;
    private Integer pageCount;
    private String extractionMethod;
    private String validationStatus;
    private String sanitizedPreview;
    private java.util.List<String> warnings = new java.util.ArrayList<>();

    public UploadedDocument() {
        this(null, null, null, null, null, 0L, null, null);
    }

    public UploadedDocument(
            String documentId,
            String sessionId,
            String originalFilename,
            String storedFilename,
            String fileType,
            long fileSize,
            String sha256,
            String uploadedAt
    ) {
        this.documentId = documentId;
        this.sessionId = sessionId;
        this.originalFilename = originalFilename;
        this.storedFilename = storedFilename;
        this.fileType = fileType;
        this.fileSize = fileSize;
        this.sha256 = sha256;
        this.uploadedAt = uploadedAt;
    }

    public String getDocumentId() { return documentId; }
    public String getSessionId() { return sessionId; }
    public String getOriginalFilename() { return originalFilename; }
    public String getStoredFilename() { return storedFilename; }
    public String getFileType() { return fileType; }
    public long getFileSize() { return fileSize; }
    public String getSha256() { return sha256; }
    public String getUploadedAt() { return uploadedAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDocumentType() { return documentType; }
    public void setDocumentType(String documentType) { this.documentType = documentType; }
    public Integer getPageCount() { return pageCount; }
    public void setPageCount(Integer pageCount) { this.pageCount = pageCount; }
    public String getExtractionMethod() { return extractionMethod; }
    public void setExtractionMethod(String extractionMethod) { this.extractionMethod = extractionMethod; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public String getSanitizedPreview() { return sanitizedPreview; }
    public void setSanitizedPreview(String sanitizedPreview) { this.sanitizedPreview = sanitizedPreview; }
    public java.util.List<String> getWarnings() { return warnings; }
    public void setWarnings(java.util.List<String> warnings) {
        this.warnings = warnings == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(warnings);
    }
}

