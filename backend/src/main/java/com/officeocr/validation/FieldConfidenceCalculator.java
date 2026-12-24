package com.officeocr.validation;

import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.SourceEvidence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Calibrated composite confidence engine combining OCR confidence, method reliability,
 * field-specific source priority, entity identity verification, and format validation (Section 27).
 * Never assigns artificial 100% confidence.
 */
@Service
public class FieldConfidenceCalculator {

    private final double minConfidenceThreshold;
    private final double highConfidenceThreshold;

    @Autowired
    public FieldConfidenceCalculator(
            @Value("${officeocr.validation.min-confidence-threshold:0.55}") double minConfidenceThreshold,
            @Value("${officeocr.validation.high-confidence-threshold:0.80}") double highConfidenceThreshold
    ) {
        this.minConfidenceThreshold = minConfidenceThreshold;
        this.highConfidenceThreshold = highConfidenceThreshold;
    }

    public FieldConfidenceCalculator() {
        this(0.55, 0.80);
    }

    public double computeConfidence(
            FieldCandidate candidate,
            int sourcePriority,
            boolean identityVerified,
            boolean formatValid
    ) {
        if (!formatValid) {
            return 0.15;
        }
        SourceEvidence ev = candidate.getEvidence();
        String idStatus = ev != null ? ev.identityMatchStatus() : null;
        if ("MISMATCH".equalsIgnoreCase(idStatus)) {
            return 0.0;
        }

        double ocrBase = (ev != null && ev.ocrConfidence() != null)
                ? Math.max(0.25, Math.min(0.98, ev.ocrConfidence()))
                : 0.90;

        String method = ev != null && ev.extractionMethod() != null ? ev.extractionMethod() : "";
        double methodBonus = switch (method) {
            case "MULTI_VARIANT_VERIFIED", "CALCULATED_VALUE", "DERIVED_FROM_FRADD" -> 0.06;
            case "POSITION_BASED", "TABLE_CELL" -> 0.04;
            case "EXACT_LABEL", "REGEX_VALIDATED" -> 0.03;
            case "USER_CONFIGURED_DEFAULT" -> -0.10;
            default -> 0.0;
        };

        double priorityFactor = (sourcePriority >= 90) ? 0.05 : (sourcePriority >= 70 ? 0.0 : -0.08);
        double identityFactor = "MATCHED".equalsIgnoreCase(idStatus) || identityVerified
                ? 0.03
                : ("UNVERIFIED".equalsIgnoreCase(idStatus) ? -0.22 : 0.0);

        double raw = ocrBase + methodBonus + priorityFactor + identityFactor;
        double clamped = Math.max(0.10, Math.min(0.98, raw));
        return Math.round(clamped * 1000.0) / 1000.0;
    }

    public boolean meetsMinimumThreshold(double confidence) {
        return confidence >= minConfidenceThreshold;
    }

    public double getMinConfidenceThreshold() {
        return minConfidenceThreshold;
    }

    public double getHighConfidenceThreshold() {
        return highConfidenceThreshold;
    }
}

