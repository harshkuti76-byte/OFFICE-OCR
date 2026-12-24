package com.officeocr.guarantor;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Bounded, case-insensitive guarantor filename classifier.
 * Recognizes G1/G2/G3 and GUARANTOR 1/2/3/01/02/03 with spaces, underscores, hyphens,
 * and extra person names while ensuring G1 NEVER matches G10.
 */
@Service
public class GuarantorFilenameClassifier {

    public enum MatchState {
        NOT_GUARANTOR,
        ASSIGNED,
        AMBIGUOUS
    }

    public record Classification(
            MatchState state,
            Integer guarantorNumber,
            String docSubtype,
            String normalizedName,
            String reason
    ) {
        public boolean isGuarantorDocument() {
            return state == MatchState.ASSIGNED || state == MatchState.AMBIGUOUS;
        }
    }

    // Matches GUARANTOR 1, GUARANTOR1, GUARANTOR_02, GUARANTOR-3, GUARANTOR 10 (to reject out-of-range!)
    private static final Pattern GUARANTOR_WORD_NUM_RE = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])GUARANTOR[\\s_\\-]*(\\d+)(?![A-Za-z0-9])"
    );
    // Matches G1, G2, G3, G01, G10 (bounded so G1 NEVER matches G10!)
    private static final Pattern G_SHORT_NUM_RE = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])G(\\d+)(?![A-Za-z0-9])"
    );
    private static final Pattern GUARANTOR_WORD_ONLY_RE = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])GUARANTOR(?![A-Za-z0-9])"
    );

    public Classification classify(String filename) {
        if (filename == null || filename.isBlank()) {
            return new Classification(MatchState.NOT_GUARANTOR, null, "UNKNOWN", "", "Empty filename");
        }
        String base = filename;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        String norm = base.replaceAll("[_\\-]+", " ").replaceAll("\\s+", " ").trim();
        String upper = norm.toUpperCase(Locale.ROOT);

        Set<Integer> validFound = new LinkedHashSet<>();
        Set<Integer> outOfRangeFound = new LinkedHashSet<>();

        Matcher mw = GUARANTOR_WORD_NUM_RE.matcher(filename);
        while (mw.find()) {
            int n = parseLeadingInt(mw.group(1));
            if (n >= 1 && n <= 3) validFound.add(n);
            else outOfRangeFound.add(n);
        }

        Matcher mg = G_SHORT_NUM_RE.matcher(norm);
        while (mg.find()) {
            int n = parseLeadingInt(mg.group(1));
            if (n >= 1 && n <= 3) validFound.add(n);
            else outOfRangeFound.add(n);
        }

        String subtype = detectSubtype(upper);

        if (!outOfRangeFound.isEmpty() && validFound.isEmpty()) {
            // e.g. G10 or GUARANTOR 4 -> NEVER accidentally assign to G1!
            return new Classification(MatchState.AMBIGUOUS, null, subtype, norm,
                    "Guarantor number out of supported range (1-3): " + outOfRangeFound);
        }
        if (validFound.size() > 1) {
            return new Classification(MatchState.AMBIGUOUS, null, subtype, norm,
                    "Multiple guarantor numbers detected in filename: " + validFound);
        }
        if (validFound.size() == 1) {
            int gNum = validFound.iterator().next();
            return new Classification(MatchState.ASSIGNED, gNum, subtype, norm,
                    "Matched GUARANTOR " + gNum + " (" + subtype + ")");
        }
        if (GUARANTOR_WORD_ONLY_RE.matcher(upper).find()) {
            return new Classification(MatchState.AMBIGUOUS, null, subtype, norm,
                    "Filename mentions GUARANTOR without a valid number (1, 2, or 3)");
        }
        return new Classification(MatchState.NOT_GUARANTOR, null, subtype, norm, "Not a guarantor document");
    }

    public String detectSubtype(String upperText) {
        if (upperText == null || upperText.isBlank()) return "UNKNOWN";
        if (upperText.contains("TRANSUNION CIBIL") || upperText.contains("CIBIL")) return "PERSONAL_CIBIL";
        if (upperText.contains("CRIF HIGH MARK") || upperText.contains("CRIF") || upperText.contains("CIRIF")) return "PERSONAL_CRIF";
        boolean hasPan = upperText.contains("PAN CARD") || upperText.contains("PANCARD")
                || Pattern.compile("(?<![A-Z])PAN(?![A-Z])").matcher(upperText).find();
        boolean hasAadhaar = upperText.contains("AADHAAR") || upperText.contains("AADHAR") || upperText.contains("ADHAR") || upperText.contains("ADDHAR");
        if (hasPan && hasAadhaar) return "COMBINED_PAN_AADHAAR";
        if (hasPan) return "PAN_CARD";
        if (hasAadhaar) return "AADHAAR_CARD";
        if (upperText.contains("PROFILE") || upperText.contains("BIODATA") || upperText.contains("BIO DATA")
                || upperText.contains("APPLICATION") || upperText.contains("QUALIFICATION") || upperText.contains("BACKGROUND")) {
            return "GUARANTOR_PROFILE";
        }
        return "UNKNOWN";
    }

    private int parseLeadingInt(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}

