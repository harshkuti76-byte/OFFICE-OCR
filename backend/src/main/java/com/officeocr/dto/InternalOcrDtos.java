package com.officeocr.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

public class InternalOcrDtos {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SemanticCandidateDto(
            String semanticField,
            String entityType,
            String value,
            String rawValue,
            Integer pageNumber,
            String evidence,
            String extractionMethod,
            Double ocrConfidence,
            Double modelConfidence,
            String modelVersion,
            List<Double> boundingBox,
            String documentType,
            String validationStatus,
            String sourceLabel,
            String sourceTable,
            Integer pageWidth,
            Integer pageHeight,
            String identityMatchStatus,
            String templateId,
            String cardType,
            String ocrEngine,
            String semanticLabel,
            String documentHash,
            String sectionHeading,
            String domPath,
            Integer tableIndex,
            Integer rowIndex,
            Integer columnIndex
    ) {
        public SemanticCandidateDto(
                String semanticField,
                String entityType,
                String value,
                String rawValue,
                Integer pageNumber,
                String evidence,
                String extractionMethod,
                Double ocrConfidence,
                Double modelConfidence,
                String modelVersion,
                List<Double> boundingBox
        ) {
            this(semanticField, entityType, value, rawValue, pageNumber, evidence, extractionMethod,
                    ocrConfidence, modelConfidence, modelVersion, boundingBox, null, null,
                    null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null);
        }

        public SemanticCandidateDto(
                String semanticField,
                String entityType,
                String value,
                String rawValue,
                Integer pageNumber,
                String evidence,
                String extractionMethod,
                Double ocrConfidence,
                Double modelConfidence,
                String modelVersion,
                List<Double> boundingBox,
                String documentType,
                String validationStatus
        ) {
            this(semanticField, entityType, value, rawValue, pageNumber, evidence, extractionMethod,
                    ocrConfidence, modelConfidence, modelVersion, boundingBox, documentType, validationStatus,
                    null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null);
        }

        public SemanticCandidateDto(
                String semanticField,
                String entityType,
                String value,
                String rawValue,
                Integer pageNumber,
                String evidence,
                String extractionMethod,
                Double ocrConfidence,
                Double modelConfidence,
                String modelVersion,
                List<Double> boundingBox,
                String documentType,
                String validationStatus,
                String sourceLabel,
                String sourceTable,
                Integer pageWidth,
                Integer pageHeight,
                String identityMatchStatus
        ) {
            this(semanticField, entityType, value, rawValue, pageNumber, evidence, extractionMethod,
                    ocrConfidence, modelConfidence, modelVersion, boundingBox, documentType, validationStatus,
                    sourceLabel, sourceTable, pageWidth, pageHeight, identityMatchStatus, null, null, null, null,
                    null, null, null, null, null, null);
        }

        public SemanticCandidateDto(
                String semanticField,
                String entityType,
                String value,
                String rawValue,
                Integer pageNumber,
                String evidence,
                String extractionMethod,
                Double ocrConfidence,
                Double modelConfidence,
                String modelVersion,
                List<Double> boundingBox,
                String documentType,
                String validationStatus,
                String sourceLabel,
                String sourceTable,
                Integer pageWidth,
                Integer pageHeight,
                String identityMatchStatus,
                String templateId,
                String cardType,
                String ocrEngine,
                String semanticLabel
        ) {
            this(semanticField, entityType, value, rawValue, pageNumber, evidence, extractionMethod,
                    ocrConfidence, modelConfidence, modelVersion, boundingBox, documentType, validationStatus,
                    sourceLabel, sourceTable, pageWidth, pageHeight, identityMatchStatus, templateId, cardType,
                    ocrEngine, semanticLabel, null, null, null, null, null, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PageClassificationDto(
            int pageNumber,
            String documentType,
            List<String> detectedTypes,
            double confidence,
            List<String> matchedSignals
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CreditReportFactsDto(
            String bureau,
            String reportScope,
            String subjectName,
            String subjectPan,
            String subjectDob,
            String reportDate,
            String reportReference,
            String scoreOrRank,
            Integer totalAccounts,
            Integer activeAccounts,
            Integer closedAccounts,
            Integer overdueAccountsCount,
            Integer securedAccounts,
            Integer unsecuredAccounts,
            String creditLimit,
            String sanctionedAmount,
            String outstandingAmount,
            String currentOverdue,
            String historicalOverdue,
            Boolean historicalOverdueVerifiedAbsent,
            Boolean historicalOverdueDetected,
            Integer enquiriesCount,
            Integer maxDpd,
            Integer writtenOffAccounts,
            Integer settledAccounts,
            String suitFiledStatus,
            String wilfulDefaultStatus,
            String assetClassification,
            String amountUnit,
            String totalsSource,
            List<String> adverseStatuses,
            List<String> paymentHistoryNotes,
            List<String> rawEvidence,
            String sourceDocument,
            List<Integer> pageNumbers
    ) {
        public CreditReportFactsDto(
                String bureau,
                String reportScope,
                String subjectName,
                String subjectPan,
                String subjectDob,
                String reportDate,
                String reportReference,
                String scoreOrRank,
                Integer totalAccounts,
                Integer activeAccounts,
                Integer closedAccounts,
                Integer overdueAccountsCount,
                Integer securedAccounts,
                Integer unsecuredAccounts,
                String creditLimit,
                String sanctionedAmount,
                String outstandingAmount,
                String currentOverdue,
                String historicalOverdue,
                Integer enquiriesCount,
                Integer maxDpd,
                Integer writtenOffAccounts,
                Integer settledAccounts,
                String suitFiledStatus,
                String wilfulDefaultStatus,
                String assetClassification,
                String amountUnit,
                String totalsSource,
                List<String> adverseStatuses,
                List<String> paymentHistoryNotes,
                List<String> rawEvidence,
                String sourceDocument,
                List<Integer> pageNumbers
        ) {
            this(bureau, reportScope, subjectName, subjectPan, subjectDob, reportDate, reportReference, scoreOrRank,
                    totalAccounts, activeAccounts, closedAccounts, overdueAccountsCount, securedAccounts,
                    unsecuredAccounts, creditLimit, sanctionedAmount, outstandingAmount, currentOverdue,
                    historicalOverdue, null, null, enquiriesCount, maxDpd, writtenOffAccounts, settledAccounts,
                    suitFiledStatus, wilfulDefaultStatus, assetClassification, amountUnit, totalsSource,
                    adverseStatuses, paymentHistoryNotes, rawEvidence, sourceDocument, pageNumbers);
        }

        public CreditReportFactsDto(
                String bureau,
                String reportScope,
                String subjectName,
                String subjectPan,
                String subjectDob,
                String reportDate,
                String reportReference,
                String scoreOrRank,
                Integer totalAccounts,
                Integer activeAccounts,
                Integer closedAccounts,
                String sanctionedAmount,
                String outstandingAmount,
                String currentOverdue,
                String historicalOverdue,
                Integer enquiriesCount,
                List<String> adverseStatuses,
                List<String> paymentHistoryNotes,
                String sourceDocument,
                List<Integer> pageNumbers
        ) {
            this(bureau, reportScope, subjectName, subjectPan, subjectDob, reportDate, reportReference, scoreOrRank,
                    totalAccounts, activeAccounts, closedAccounts, null, null, null, null,
                    sanctionedAmount, outstandingAmount, currentOverdue, historicalOverdue, null, null,
                    enquiriesCount, null, null, null, null, null, null, "INR", null,
                    adverseStatuses, paymentHistoryNotes, List.of(), sourceDocument, pageNumbers);
        }

        public CreditReportFactsDto(
                String bureau,
                String reportScope,
                String subjectName,
                String subjectPan,
                String reportDate,
                String reportReference,
                String scoreOrRank,
                Integer totalAccounts,
                Integer activeAccounts,
                Integer closedAccounts,
                String sanctionedAmount,
                String outstandingAmount,
                String currentOverdue,
                String historicalOverdue,
                Integer enquiriesCount,
                List<String> adverseStatuses,
                List<String> paymentHistoryNotes,
                String sourceDocument,
                List<Integer> pageNumbers
        ) {
            this(bureau, reportScope, subjectName, subjectPan, null, reportDate, reportReference, scoreOrRank,
                    totalAccounts, activeAccounts, closedAccounts, null, null, null, null,
                    sanctionedAmount, outstandingAmount, currentOverdue, historicalOverdue, null, null,
                    enquiriesCount, null, null, null, null, null, null, "INR", null,
                    adverseStatuses, paymentHistoryNotes, List.of(), sourceDocument, pageNumbers);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BackgroundFactsDto(
            String sourceDocumentType,
            String firmName,
            String legalName,
            String proprietorName,
            String pan,
            String gstin,
            String businessAddress,
            List<String> additionalAddresses,
            String businessActivity,
            String constitution,
            String financialYear,
            String assessmentYear,
            String commencementDate,
            String establishmentInfo,
            String businessExperience,
            String creditPurpose,
            String turnoverAmount,
            String purchaseAmount,
            String salesTotal,
            String purchaseTotal,
            String reportingPeriod,
            List<String> notes,
            String sourceDocument,
            List<Integer> pageNumbers
    ) {
        public BackgroundFactsDto(
                String sourceDocumentType,
                String firmName,
                String legalName,
                String proprietorName,
                String pan,
                String gstin,
                String businessAddress,
                List<String> additionalAddresses,
                String businessActivity,
                String constitution,
                String financialYear,
                String assessmentYear,
                String commencementDate,
                String establishmentInfo,
                String turnoverAmount,
                String purchaseAmount,
                String salesTotal,
                String purchaseTotal,
                String reportingPeriod,
                List<String> notes,
                String sourceDocument,
                List<Integer> pageNumbers
        ) {
            this(sourceDocumentType, firmName, legalName, proprietorName, pan, gstin, businessAddress,
                    additionalAddresses, businessActivity, constitution, financialYear, assessmentYear,
                    commencementDate, establishmentInfo, null, null, turnoverAmount, purchaseAmount,
                    salesTotal, purchaseTotal, reportingPeriod, notes, sourceDocument, pageNumbers);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InternalDocumentResultDto(
            String documentId,
            String filename,
            String documentType,
            int totalPages,
            int processedPages,
            int failedPages,
            int textChars,
            String ocrEngine,
            Double processingDurationMs,
            List<SemanticCandidateDto> candidates,
            List<PageClassificationDto> pageClassifications,
            List<CreditReportFactsDto> creditReportFacts,
            List<BackgroundFactsDto> backgroundFacts,
            List<String> warnings,
            List<String> errors
    ) {
        public InternalDocumentResultDto(
                String documentId,
                String filename,
                String documentType,
                int totalPages,
                int processedPages,
                int failedPages,
                int textChars,
                String ocrEngine,
                Double processingDurationMs,
                List<SemanticCandidateDto> candidates,
                List<String> errors
        ) {
            this(documentId, filename, documentType, totalPages, processedPages, failedPages,
                    textChars, ocrEngine, processingDurationMs, candidates,
                    List.of(), List.of(), List.of(), List.of(), errors);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InternalJobStatusDto(
            String jobId,
            String status,
            String idempotencyKey,
            int totalDocuments,
            int processedDocuments,
            String error
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InternalJobResultDto(
            String jobId,
            String status,
            List<InternalDocumentResultDto> documents,
            List<String> errors
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InternalReextractResultDto(
            String fieldCode,
            String filename,
            Integer pageNumber,
            List<SemanticCandidateDto> candidates,
            List<String> warnings,
            Double durationMs,
            Boolean reusedCache
    ) {}
}
