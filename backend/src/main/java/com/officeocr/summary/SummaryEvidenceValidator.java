package com.officeocr.summary;

import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SummaryEvidence;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Validates generated or manually edited summaries:
 * - Blocks unresolved template placeholders, "null", "undefined", "NaN", or empty brackets.
 * - Blocks prohibited subjective lending-decision claims.
 * - Blocks raw PAN / 12-digit Aadhaar leakage inside background summaries.
 * - Computes calibrated confidence bounded [0.10, 0.98].
 */
@Component
public class SummaryEvidenceValidator {

    private static final Pattern PLACEHOLDER_RE = Pattern.compile("\\[[A-Z0-9_']+\\]|\\{\\{.*?\\}\\}|\\{[a-zA-Z0-9_']+\\}|\\[\\s*\\]");
    private static final Pattern LITERAL_BAD_RE = Pattern.compile("\\b(?:null|undefined|nan)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RAW_PAN_RE = Pattern.compile("\\b[A-Z]{5}[0-9]{4}[A-Z]\\b");
    private static final Pattern RAW_AADHAAR_RE = Pattern.compile("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}\\b");

    private static final List<String> BANNED_DECISION_PHRASES = List.of(
            "financially sound",
            "good market reputation",
            "credit history is satisfactory",
            "repayment history is satisfactory",
            "borrower has no defaults",
            "eligible for a loan",
            "loan should be approved",
            "recommended for sanction",
            "sound financial discipline",
            "timely debt servicing",
            "ethical business practices",
            "extensive industry experience",
            "strong customer relationships",
            "growing market demand"
    );

    public List<String> validateGeneratedText(String fieldCode, String text) {
        List<String> errors = new ArrayList<>();
        if (text == null || text.isBlank()) {
            errors.add("Summary text cannot be empty.");
            return errors;
        }
        if (PLACEHOLDER_RE.matcher(text).find()) {
            errors.add("Unresolved template placeholder or empty brackets detected in summary.");
        }
        String low = text.toLowerCase(Locale.ROOT);
        if (LITERAL_BAD_RE.matcher(text).find()) {
            errors.add("Invalid literal placeholder (null/undefined/NaN) detected in summary.");
        }
        for (String banned : BANNED_DECISION_PHRASES) {
            if (low.contains(banned)) {
                errors.add("Prohibited lending-decision phrase ('" + banned + "') is not allowed in factual summaries.");
            }
        }
        if ("PROPBACKGROUND'".equalsIgnoreCase(fieldCode) || "FBACKGROUND'".equalsIgnoreCase(fieldCode)) {
            if (RAW_PAN_RE.matcher(text).find()) {
                errors.add("Full PAN number must not be exposed in background summary paragraphs.");
            }
            if (RAW_AADHAAR_RE.matcher(text).find()) {
                errors.add("Full 12-digit Aadhaar number must not be exposed in background summary paragraphs.");
            }
        }
        return errors;
    }

    public double calculateSummaryConfidence(
            ProcessingSession session,
            SummaryEvidence evidence,
            List<String> requiredUpstreamCodes,
            boolean identityVerified,
            double completenessRatio
    ) {
        if (evidence == null || evidence.getGeneratedText() == null || evidence.getGeneratedText().isBlank()) {
            return 0.0;
        }
        double score = 0.60;
        if (identityVerified) {
            score += 0.14;
        } else {
            score -= 0.15;
        }
        score += 0.18 * Math.max(0.0, Math.min(1.0, completenessRatio));

        boolean anyInvalid = false;
        boolean anyConflict = false;
        double upstreamConfSum = 0.0;
        int upstreamCount = 0;

        for (String code : requiredUpstreamCodes) {
            ExtractedField f = session.getFields().get(code);
            if (f == null) continue;
            if ("INVALID".equalsIgnoreCase(f.getValidationStatus())) anyInvalid = true;
            if ("CONFLICT_PENDING".equalsIgnoreCase(f.getStatus())) anyConflict = true;
            if (f.getConfidenceScore() != null) {
                upstreamConfSum += f.getConfidenceScore();
                upstreamCount++;
            }
        }

        if (upstreamCount > 0) {
            double avgUpstream = upstreamConfSum / upstreamCount;
            score = (score * 0.7) + (avgUpstream * 0.3);
        }
        if (anyInvalid) score -= 0.35;
        if (anyConflict) score -= 0.25;
        if (evidence.getWarnings() != null && !evidence.getWarnings().isEmpty()) {
            score -= 0.05;
        }
        double clamped = Math.max(0.10, Math.min(0.98, score));
        return Math.round(clamped * 1000.0) / 1000.0;
    }
}

