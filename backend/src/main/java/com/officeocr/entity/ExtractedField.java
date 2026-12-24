package com.officeocr.entity;

import java.util.ArrayList;
import java.util.List;

public class ExtractedField {
    private int rowNumber;
    private String fieldCode;
    private String description;
    private String entityType;
    private boolean enabled;
    private int processingPhase;
    private String extractionStrategy;
    private String value;
    private String status;
    private String sourceDocument;
    private String employeeVerificationStatus = "NOT_APPLICABLE";
    private String validationStatus = "PENDING";
    private String validationReason;
    private Double confidenceScore;
    private String matchedEntity;
    private List<FieldCandidate> candidates = new ArrayList<>();
    private List<String> warnings = new ArrayList<>();

    public ExtractedField() {}

    public ExtractedField(int rowNumber, String fieldCode, String description, String entityType, boolean enabled) {
        this(rowNumber, fieldCode, description, entityType, enabled, enabled ? 4 : 0, enabled ? "DIRECT" : "DISABLED");
    }

    public ExtractedField(
            int rowNumber,
            String fieldCode,
            String description,
            String entityType,
            boolean enabled,
            int processingPhase,
            String extractionStrategy
    ) {
        this.rowNumber = rowNumber;
        this.fieldCode = fieldCode;
        this.description = description;
        this.entityType = entityType;
        this.enabled = enabled;
        this.processingPhase = processingPhase;
        this.extractionStrategy = extractionStrategy;
        if (!enabled) {
            this.status = "DISABLED";
            this.validationStatus = "NOT_APPLICABLE";
        } else if ("DEFERRED_SUMMARY".equals(extractionStrategy)) {
            this.status = "DEFERRED_SUMMARY";
            this.validationStatus = "NOT_APPLICABLE";
        } else {
            this.status = "MISSING";
            this.validationStatus = "MISSING";
        }
    }

    public boolean employeeApproved() {
        return "APPROVED".equals(status) || "CONFIRMED".equals(status) || "CORRECTED".equals(status)
                || "MANUALLY_CORRECTED".equals(employeeVerificationStatus);
    }

    public int getRowNumber() { return rowNumber; }
    public String getFieldCode() { return fieldCode; }
    public String getDescription() { return description; }
    public String getEntityType() { return entityType; }
    public boolean isEnabled() { return enabled; }
    public int getProcessingPhase() { return processingPhase; }
    public String getExtractionStrategy() { return extractionStrategy; }
    public String getValue() { return value; }
    public void setValue(String value) { this.value = value; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSourceDocument() { return sourceDocument; }
    public void setSourceDocument(String sourceDocument) { this.sourceDocument = sourceDocument; }
    public String getEmployeeVerificationStatus() { return employeeVerificationStatus; }
    public void setEmployeeVerificationStatus(String employeeVerificationStatus) { this.employeeVerificationStatus = employeeVerificationStatus; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public String getValidationReason() { return validationReason; }
    public void setValidationReason(String validationReason) { this.validationReason = validationReason; }
    public Double getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(Double confidenceScore) { this.confidenceScore = confidenceScore; }
    public String getMatchedEntity() { return matchedEntity; }
    public void setMatchedEntity(String matchedEntity) { this.matchedEntity = matchedEntity; }
    public List<FieldCandidate> getCandidates() { return candidates; }
    public void setCandidates(List<FieldCandidate> candidates) { this.candidates = candidates; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }
}
