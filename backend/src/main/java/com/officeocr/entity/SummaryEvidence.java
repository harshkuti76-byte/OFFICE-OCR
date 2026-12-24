package com.officeocr.entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Full provenance and validation metadata for a Phase 6 generated summary field.
 */
public class SummaryEvidence {
    private String fieldCode;
    private String generatedText;
    private List<String> sourceDocuments = new ArrayList<>();
    private List<Integer> sourcePageNumbers = new ArrayList<>();
    private Map<String, String> supportingFacts = new LinkedHashMap<>();
    private List<String> rawEvidence = new ArrayList<>();
    private List<List<Double>> boundingBoxes = new ArrayList<>();
    private List<String> sourceFieldDependencies = new ArrayList<>();
    private String validationStatus = "PENDING";
    private String templateVersion = "phase6-v1";
    private String generatedAt;
    private Double confidenceScore;
    private boolean manuallyEdited = false;
    private boolean outdated = false;
    private String calculationMethod;
    private String dataOrigin = "OCR_EXTRACTED";
    private List<String> warnings = new ArrayList<>();

    public SummaryEvidence() {}

    public String getFieldCode() { return fieldCode; }
    public void setFieldCode(String fieldCode) { this.fieldCode = fieldCode; }
    public String getGeneratedText() { return generatedText; }
    public void setGeneratedText(String generatedText) { this.generatedText = generatedText; }
    public List<String> getSourceDocuments() { return sourceDocuments; }
    public void setSourceDocuments(List<String> sourceDocuments) {
        this.sourceDocuments = sourceDocuments == null ? new ArrayList<>() : new ArrayList<>(sourceDocuments);
    }
    public List<Integer> getSourcePageNumbers() { return sourcePageNumbers; }
    public void setSourcePageNumbers(List<Integer> sourcePageNumbers) {
        this.sourcePageNumbers = sourcePageNumbers == null ? new ArrayList<>() : new ArrayList<>(sourcePageNumbers);
    }
    public Map<String, String> getSupportingFacts() { return supportingFacts; }
    public void setSupportingFacts(Map<String, String> supportingFacts) {
        this.supportingFacts = supportingFacts == null ? new LinkedHashMap<>() : new LinkedHashMap<>(supportingFacts);
    }
    public List<String> getRawEvidence() { return rawEvidence; }
    public void setRawEvidence(List<String> rawEvidence) {
        this.rawEvidence = rawEvidence == null ? new ArrayList<>() : new ArrayList<>(rawEvidence);
    }
    public List<List<Double>> getBoundingBoxes() { return boundingBoxes; }
    public void setBoundingBoxes(List<List<Double>> boundingBoxes) {
        this.boundingBoxes = boundingBoxes == null ? new ArrayList<>() : new ArrayList<>(boundingBoxes);
    }
    public List<String> getSourceFieldDependencies() { return sourceFieldDependencies; }
    public void setSourceFieldDependencies(List<String> sourceFieldDependencies) {
        this.sourceFieldDependencies = sourceFieldDependencies == null ? new ArrayList<>() : new ArrayList<>(sourceFieldDependencies);
    }
    public String getValidationStatus() { return validationStatus; }
    public void setValidationStatus(String validationStatus) { this.validationStatus = validationStatus; }
    public String getTemplateVersion() { return templateVersion; }
    public void setTemplateVersion(String templateVersion) { this.templateVersion = templateVersion; }
    public String getGeneratedAt() { return generatedAt; }
    public void setGeneratedAt(String generatedAt) { this.generatedAt = generatedAt; }
    public Double getConfidenceScore() { return confidenceScore; }
    public void setConfidenceScore(Double confidenceScore) { this.confidenceScore = confidenceScore; }
    public boolean isManuallyEdited() { return manuallyEdited; }
    public void setManuallyEdited(boolean manuallyEdited) { this.manuallyEdited = manuallyEdited; }
    public boolean isOutdated() { return outdated; }
    public void setOutdated(boolean outdated) { this.outdated = outdated; }
    public String getCalculationMethod() { return calculationMethod; }
    public void setCalculationMethod(String calculationMethod) { this.calculationMethod = calculationMethod; }
    public String getDataOrigin() { return dataOrigin; }
    public void setDataOrigin(String dataOrigin) { this.dataOrigin = dataOrigin; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) {
        this.warnings = warnings == null ? new ArrayList<>() : new ArrayList<>(warnings);
    }
}

