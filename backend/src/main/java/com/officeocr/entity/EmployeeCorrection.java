package com.officeocr.entity;

public record EmployeeCorrection(
        String fieldCode,
        String previousValue,
        String correctedValue,
        String correctedAt,
        boolean approvedForTraining,
        String documentType,
        String sourceEvidence,
        String correctionReason,
        String extractionVersion
) {
    public EmployeeCorrection(
            String fieldCode,
            String previousValue,
            String correctedValue,
            String correctedAt,
            boolean approvedForTraining
    ) {
        this(fieldCode, previousValue, correctedValue, correctedAt, approvedForTraining, null, null, null, "phase5-v1");
    }
}

