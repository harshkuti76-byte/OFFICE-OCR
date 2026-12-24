package com.officeocr.entity;

import java.util.List;

public record FieldConflict(
        String fieldCode,
        String description,
        List<FieldCandidate> candidates,
        String resolvedValue,
        boolean resolved,
        String conflictReason,
        String verificationStatus
) {
    public FieldConflict(
            String fieldCode,
            String description,
            List<FieldCandidate> candidates,
            String resolvedValue,
            boolean resolved
    ) {
        this(
                fieldCode,
                description,
                candidates,
                resolvedValue,
                resolved,
                "Multiple conflicting candidate values detected",
                resolved ? "APPROVED" : "CONFIRMATION_REQUIRED"
        );
    }
}

