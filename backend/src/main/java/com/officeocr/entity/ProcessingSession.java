package com.officeocr.entity;

import com.officeocr.dto.InternalOcrDtos.BackgroundFactsDto;
import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ProcessingSession {
    private final String sessionId;
    private final String tokenHash;
    private final String createdAt;
    private ProcessingState status = ProcessingState.UPLOADED;
    private String pythonJobId;
    private int progressPercent = 0;
    private String progressStage = "created";
    private boolean cancelled = false;
    private LocalDate ageReferenceDate;
    private Integer ageMonths;
    private Integer ageDays;
    private LocalDate reviewDate;
    private String firmNameResolved;
    private String proprietorNameResolved;
    private String proprietorFatherNameResolved;
    private String proprietorPanResolved;
    private String proprietorDobResolved;
    private String originalPersonalCibilDate;
    private String originalPersonalCrifDate;
    private String pcrifSourcePolicy = "PERSONAL_CRIF";
    private boolean pcrifPolicyConfirmed = false;
    private String originalCommercialCrifScore;
    private String originalPersonalCrifScore;
    private InternalJobResultDto lastOcrResult;
    private long ocrDurationMs = 0L;
    private long validationDurationMs = 0L;
    private long summaryGenerationDurationMs = 0L;
    private boolean factoryAddressFollowsRegistered = true;
    private boolean firmIdentityVerified = false;
    private boolean proprietorIdentityVerified = false;
    private final List<UploadedDocument> documents = new ArrayList<>();
    private final Map<String, ExtractedField> fields = new LinkedHashMap<>();
    private final List<FieldConflict> conflicts = new ArrayList<>();
    private final List<EmployeeCorrection> corrections = new ArrayList<>();
    private final List<CreditReportFactsDto> creditReportFacts = new ArrayList<>();
    private final List<BackgroundFactsDto> backgroundFacts = new ArrayList<>();
    private final Map<String, SummaryEvidence> summaryMetadata = new LinkedHashMap<>();
    private final Map<String, ExtractedField> g1Fields = new LinkedHashMap<>();
    private final Map<String, ExtractedField> g2Fields = new LinkedHashMap<>();
    private final Map<String, ExtractedField> g3Fields = new LinkedHashMap<>();
    private final List<String> unassignedGuarantorDocuments = new ArrayList<>();
    private final Map<String, Integer> documentGuarantorOverrides = new LinkedHashMap<>();
    private final List<String> errors = new ArrayList<>();

    public ProcessingSession() {
        this.sessionId = null;
        this.tokenHash = null;
        this.createdAt = null;
    }

    public ProcessingSession(String sessionId, String tokenHash, String createdAt) {
        this.sessionId = sessionId;
        this.tokenHash = tokenHash;
        this.createdAt = createdAt;
    }

    public String getSessionId() { return sessionId; }
    public String getTokenHash() { return tokenHash; }
    public String getCreatedAt() { return createdAt; }
    public ProcessingState getStatus() { return status; }
    public void setStatus(ProcessingState status) { this.status = status; }
    public String getPythonJobId() { return pythonJobId; }
    public void setPythonJobId(String pythonJobId) { this.pythonJobId = pythonJobId; }
    public int getProgressPercent() { return progressPercent; }
    public void setProgressPercent(int progressPercent) { this.progressPercent = progressPercent; }
    public String getProgressStage() { return progressStage; }
    public void setProgressStage(String progressStage) { this.progressStage = progressStage; }
    public boolean isCancelled() { return cancelled; }
    public void setCancelled(boolean cancelled) { this.cancelled = cancelled; }
    public LocalDate getAgeReferenceDate() { return ageReferenceDate; }
    public void setAgeReferenceDate(LocalDate ageReferenceDate) { this.ageReferenceDate = ageReferenceDate; }
    public Integer getAgeMonths() { return ageMonths; }
    public void setAgeMonths(Integer ageMonths) { this.ageMonths = ageMonths; }
    public Integer getAgeDays() { return ageDays; }
    public void setAgeDays(Integer ageDays) { this.ageDays = ageDays; }
    public LocalDate getReviewDate() { return reviewDate; }
    public void setReviewDate(LocalDate reviewDate) { this.reviewDate = reviewDate; }
    public String getFirmNameResolved() { return firmNameResolved; }
    public void setFirmNameResolved(String firmNameResolved) { this.firmNameResolved = firmNameResolved; }
    public String getProprietorNameResolved() { return proprietorNameResolved; }
    public void setProprietorNameResolved(String proprietorNameResolved) { this.proprietorNameResolved = proprietorNameResolved; }
    public String getProprietorFatherNameResolved() { return proprietorFatherNameResolved; }
    public void setProprietorFatherNameResolved(String proprietorFatherNameResolved) { this.proprietorFatherNameResolved = proprietorFatherNameResolved; }
    public String getProprietorPanResolved() { return proprietorPanResolved; }
    public void setProprietorPanResolved(String proprietorPanResolved) { this.proprietorPanResolved = proprietorPanResolved; }
    public String getProprietorDobResolved() { return proprietorDobResolved; }
    public void setProprietorDobResolved(String proprietorDobResolved) { this.proprietorDobResolved = proprietorDobResolved; }
    public String getOriginalPersonalCibilDate() { return originalPersonalCibilDate; }
    public void setOriginalPersonalCibilDate(String originalPersonalCibilDate) { this.originalPersonalCibilDate = originalPersonalCibilDate; }
    public String getOriginalPersonalCrifDate() { return originalPersonalCrifDate; }
    public void setOriginalPersonalCrifDate(String originalPersonalCrifDate) { this.originalPersonalCrifDate = originalPersonalCrifDate; }
    public String getPcrifSourcePolicy() { return pcrifSourcePolicy; }
    public void setPcrifSourcePolicy(String pcrifSourcePolicy) { this.pcrifSourcePolicy = pcrifSourcePolicy; }
    public boolean isPcrifPolicyConfirmed() { return pcrifPolicyConfirmed; }
    public void setPcrifPolicyConfirmed(boolean pcrifPolicyConfirmed) { this.pcrifPolicyConfirmed = pcrifPolicyConfirmed; }
    public String getOriginalCommercialCrifScore() { return originalCommercialCrifScore; }
    public void setOriginalCommercialCrifScore(String originalCommercialCrifScore) { this.originalCommercialCrifScore = originalCommercialCrifScore; }
    public String getOriginalPersonalCrifScore() { return originalPersonalCrifScore; }
    public void setOriginalPersonalCrifScore(String originalPersonalCrifScore) { this.originalPersonalCrifScore = originalPersonalCrifScore; }
    public InternalJobResultDto getLastOcrResult() { return lastOcrResult; }
    public void setLastOcrResult(InternalJobResultDto lastOcrResult) { this.lastOcrResult = lastOcrResult; }
    public long getOcrDurationMs() { return ocrDurationMs; }
    public void setOcrDurationMs(long ocrDurationMs) { this.ocrDurationMs = ocrDurationMs; }
    public long getValidationDurationMs() { return validationDurationMs; }
    public void setValidationDurationMs(long validationDurationMs) { this.validationDurationMs = validationDurationMs; }
    public long getSummaryGenerationDurationMs() { return summaryGenerationDurationMs; }
    public void setSummaryGenerationDurationMs(long summaryGenerationDurationMs) { this.summaryGenerationDurationMs = summaryGenerationDurationMs; }
    public boolean isFactoryAddressFollowsRegistered() { return factoryAddressFollowsRegistered; }
    public void setFactoryAddressFollowsRegistered(boolean factoryAddressFollowsRegistered) { this.factoryAddressFollowsRegistered = factoryAddressFollowsRegistered; }
    public boolean isFirmIdentityVerified() { return firmIdentityVerified; }
    public void setFirmIdentityVerified(boolean firmIdentityVerified) { this.firmIdentityVerified = firmIdentityVerified; }
    public boolean isProprietorIdentityVerified() { return proprietorIdentityVerified; }
    public void setProprietorIdentityVerified(boolean proprietorIdentityVerified) { this.proprietorIdentityVerified = proprietorIdentityVerified; }
    public List<UploadedDocument> getDocuments() { return documents; }
    public Map<String, ExtractedField> getFields() { return fields; }
    public List<FieldConflict> getConflicts() { return conflicts; }
    public List<EmployeeCorrection> getCorrections() { return corrections; }
    public List<CreditReportFactsDto> getCreditReportFacts() { return creditReportFacts; }
    public List<BackgroundFactsDto> getBackgroundFacts() { return backgroundFacts; }
    public Map<String, SummaryEvidence> getSummaryMetadata() { return summaryMetadata; }
    public Map<String, ExtractedField> getG1Fields() { return g1Fields; }
    public Map<String, ExtractedField> getG2Fields() { return g2Fields; }
    public Map<String, ExtractedField> getG3Fields() { return g3Fields; }
    public Map<String, ExtractedField> getGuarantorFields(int guarantorNumber) {
        return switch (guarantorNumber) {
            case 1 -> g1Fields;
            case 2 -> g2Fields;
            case 3 -> g3Fields;
            default -> throw new IllegalArgumentException("Guarantor number must be 1, 2, or 3");
        };
    }
    public List<String> getUnassignedGuarantorDocuments() { return unassignedGuarantorDocuments; }
    public Map<String, Integer> getDocumentGuarantorOverrides() { return documentGuarantorOverrides; }
    public List<String> getErrors() { return errors; }
}
