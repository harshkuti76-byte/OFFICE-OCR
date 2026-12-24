package com.officeocr.entity;

import java.util.ArrayList;
import java.util.List;

public class FieldCandidate {
    private String candidateId;
    private String fieldCode;
    private String semanticField;
    private String entityType;
    private String originalValue;
    private String normalizedValue;
    private SourceEvidence evidence;
    private String validationStatus;
    private List<String> warnings = new ArrayList<>();
    private int sourcePriority = 50;
    private Double confidenceScore;
    private String validationReason;
    private String matchedEntity;

    public FieldCandidate() {}

    public FieldCandidate(
            String candidateId,
            String fieldCode,
            String semanticField,
            String entityType,
            String originalValue,
            String normalizedValue,
            SourceEvidence evidence,
            String validationStatus,
            List<String> warnings
    ) {
        this.candidateId = candidateId;
        this.fieldCode = fieldCode;
        this.semanticField = semanticField;
        this.entityType = entityType;
        this.originalValue = originalValue;
        this.normalizedValue = normalizedValue;
        this.evidence = evidence;
        this.validationStatus = validationStatus;
        if (warnings != null) {
            this.warnings = new ArrayList<>(warnings);
        }
    }

    public String getCandidateId() { return candidateId; }
    public String getFieldCode() { return fieldCode; }
    public String getSemanticField() { return semanticField; }
    public String getEntityType() { return entityType; }
    public String getOriginalValue() { return originalValue; }
    public String getNormalizedValue() { return normalizedValue; }
    public SourceEvidence getEvidence() { return evidence; }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) {
        this.warnings = warnings == null ? new ArrayList<>() : new ArrayList<>(warnings);
    }
    public int getSourcePriority() { return sourcePriority; }
    public void setSourcePriority(int sourcePriority) { this.sourcePriority = sourcePriority; }
    public Double getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(Double confidenceScore) { this.confidenceScore = confidenceScore; }
    public String getValidationReason() { return validationReason; }
    public void setValidationReason(String validationReason) { this.validationReason = validationReason; }
    public String getMatchedEntity() { return matchedEntity; }
    public void setMatchedEntity(String matchedEntity) { this.matchedEntity = matchedEntity; }
}

