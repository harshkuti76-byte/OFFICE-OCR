package com.officeocr.entity;

import java.util.List;

public record SourceEvidence(
        String documentId,
        String documentName,
        Integer pageNumber,
        String supportingText,
        String extractionMethod,
        Double ocrConfidence,
        List<Double> boundingBox,
        String documentType,
        String sourceLabel,
        String sourceTable,
        String identityMatchStatus,
        Integer pageWidth,
        Integer pageHeight,
        String templateId,
        String cardType,
        String ocrEngine,
        String documentHash,
        String sectionHeading,
        String domPath,
        Integer tableIndex,
        Integer rowIndex,
        Integer columnIndex
) {
    public SourceEvidence(
            String documentId,
            String documentName,
            Integer pageNumber,
            String supportingText,
            String extractionMethod,
            Double ocrConfidence,
            List<Double> boundingBox
    ) {
        this(documentId, documentName, pageNumber, supportingText, extractionMethod,
                ocrConfidence, boundingBox, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public SourceEvidence(
            String documentId,
            String documentName,
            Integer pageNumber,
            String supportingText,
            String extractionMethod,
            Double ocrConfidence,
            List<Double> boundingBox,
            String documentType,
            String sourceLabel,
            String sourceTable,
            String identityMatchStatus,
            Integer pageWidth,
            Integer pageHeight
    ) {
        this(documentId, documentName, pageNumber, supportingText, extractionMethod,
                ocrConfidence, boundingBox, documentType, sourceLabel, sourceTable,
                identityMatchStatus, pageWidth, pageHeight, null, null, null,
                null, null, null, null, null, null);
    }

    public SourceEvidence(
            String documentId,
            String documentName,
            Integer pageNumber,
            String supportingText,
            String extractionMethod,
            Double ocrConfidence,
            List<Double> boundingBox,
            String documentType,
            String sourceLabel,
            String sourceTable,
            String identityMatchStatus,
            Integer pageWidth,
            Integer pageHeight,
            String templateId,
            String cardType,
            String ocrEngine
    ) {
        this(documentId, documentName, pageNumber, supportingText, extractionMethod,
                ocrConfidence, boundingBox, documentType, sourceLabel, sourceTable,
                identityMatchStatus, pageWidth, pageHeight, templateId, cardType, ocrEngine,
                null, null, null, null, null, null);
    }
}
