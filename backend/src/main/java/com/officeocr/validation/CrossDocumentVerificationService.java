package com.officeocr.validation;

import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.FieldConflict;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.extraction.FirmIdentityService;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Distinguishes benign formatting differences from genuine document conflicts and checks
 * cross-field consistency such as GSTIN embedded PAN vs FPAN' / proprietorship PROPPAN' (Sections 11, 24).
 */
@Service
public class CrossDocumentVerificationService {

    private static final Pattern PIN_RE = Pattern.compile("\\b([1-9][0-9]{5})\\b");
    private static final Pattern BUILDING_NO_RE = Pattern.compile("(?:plot|flat|door|shop|survey|house|block|no\\.?)[\\s.:#-]*([0-9]+[a-z]?)", Pattern.CASE_INSENSITIVE);

    private final FirmIdentityService firmIdentityService;
    private final FieldValidationService validationService;

    public CrossDocumentVerificationService(
            FirmIdentityService firmIdentityService,
            FieldValidationService validationService
    ) {
        this.firmIdentityService = firmIdentityService;
        this.validationService = validationService;
    }

    public boolean valuesFormattingEquivalent(String fieldCode, String a, String b) {
        if (a == null || b == null) return false;
        String ta = a.trim();
        String tb = b.trim();
        if (ta.equalsIgnoreCase(tb)) return true;

        String code = fieldCode == null ? "" : fieldCode.toUpperCase(Locale.ROOT);
        if ("FNAME'".equals(code)) {
            return firmIdentityService.firmNamesEquivalent(ta, tb);
        }
        if ("FRADD'".equals(code) || "FFADD'".equals(code) || "PROPADD'".equals(code)) {
            String pinA = extractPin(ta);
            String pinB = extractPin(tb);
            if (pinA != null && pinB != null && !pinA.equals(pinB)) {
                return false;
            }
            String bldgA = extractLeadingNumberToken(ta);
            String bldgB = extractLeadingNumberToken(tb);
            if (bldgA != null && bldgB != null && !bldgA.equals(bldgB)) {
                return false;
            }
            String normA = normalizeLooseText(ta);
            String normB = normalizeLooseText(tb);
            if (normA.equals(normB)) return true;
            // Same PIN + same plot/building number + high token overlap (ignoring state abbreviation GJ vs Gujarat & duplicate town names)
            if (pinA != null && pinA.equals(pinB)) {
                java.util.Set<String> tokA = addressTokens(normA);
                java.util.Set<String> tokB = addressTokens(normB);
                if (!tokA.isEmpty() && !tokB.isEmpty()) {
                    long overlap = tokA.stream().filter(tokB::contains).count();
                    int minSz = Math.min(tokA.size(), tokB.size());
                    if (minSz >= 4 && overlap * 100 >= minSz * 70) {
                        return true;
                    }
                }
            }
            return false;
        }
        if ("FACTIVITY'".equals(code)) {
            return normalizeLooseText(ta).equals(normalizeLooseText(tb));
        }
        if ("FEMAILID'".equals(code)) {
            String ea = ta.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            String eb = tb.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            if (ea.equals(eb)) return true;
            int atA = ea.indexOf('@'), atB = eb.indexOf('@');
            if (atA > 0 && atB > 0 && ea.substring(atA).equals(eb.substring(atB)) && ea.length() == eb.length()) {
                int diffs = 0;
                boolean confusable = true;
                for (int i = 0; i < atA; i++) {
                    char ca = ea.charAt(i), cb = eb.charAt(i);
                    if (ca != cb) {
                        diffs++;
                        String pair = "" + ca + cb;
                        if (!"5s s5 0o o0 1l l1 1i i1".contains(pair)) {
                            confusable = false;
                        }
                    }
                }
                if (diffs == 1 && confusable) return true;
            }
            return false;
        }
        if ("FMOBNO'".equals(code)) {
            String da = ta.replaceAll("\\D", "");
            String db = tb.replaceAll("\\D", "");
            if (da.length() == 12 && da.startsWith("91")) da = da.substring(2);
            if (db.length() == 12 && db.startsWith("91")) db = db.substring(2);
            return !da.isEmpty() && da.equals(db);
        }
        // Identifiers, dates, scores never collapse non-identical strings
        return ta.replaceAll("\\s+", " ").equalsIgnoreCase(tb.replaceAll("\\s+", " "));
    }

    public void verifyPanGstinConsistency(ProcessingSession session) {
        ExtractedField gstField = session.getFields().get("FGST'");
        ExtractedField fpanField = session.getFields().get("FPAN'");
        ExtractedField propPanField = session.getFields().get("PROPPAN'");
        if (gstField == null || gstField.getValue() == null) return;

        String embeddedPan = validationService.extractEmbeddedPan(gstField.getValue());
        if (embeddedPan == null) return;

        if (fpanField != null && fpanField.getValue() != null && !embeddedPan.equalsIgnoreCase(fpanField.getValue())) {
            String msg = "Cross-document mismatch: GSTIN embedded PAN (" + maskPan(embeddedPan)
                    + ") does not match FPAN' (" + maskPan(fpanField.getValue()) + ")";
            addUniqueWarning(gstField, msg);
            addUniqueWarning(fpanField, msg);
            fpanField.setStatus("CONFLICT_PENDING");
            fpanField.setValidationStatus("NEEDS_REVIEW");
            fpanField.setValidationReason(msg);
            fpanField.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            upsertConflict(session, fpanField, msg);
        }

        // Only expect embedded PAN == PROPPAN' when 4th PAN character indicates individual proprietorship ('P')
        if (embeddedPan.charAt(3) == 'P' && propPanField != null && propPanField.getValue() != null
                && !embeddedPan.equalsIgnoreCase(propPanField.getValue())) {
            String msg = "Cross-document mismatch: Proprietorship GSTIN embedded PAN (" + maskPan(embeddedPan)
                    + ") differs from PROPPAN' (" + maskPan(propPanField.getValue()) + ")";
            addUniqueWarning(gstField, msg);
            addUniqueWarning(propPanField, msg);
            propPanField.setStatus("CONFLICT_PENDING");
            propPanField.setValidationStatus("NEEDS_REVIEW");
            propPanField.setValidationReason(msg);
            propPanField.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            upsertConflict(session, propPanField, msg);
        }
    }

    private void upsertConflict(ProcessingSession session, ExtractedField field, String reason) {
        boolean exists = session.getConflicts().stream().anyMatch(c -> field.getFieldCode().equals(c.fieldCode()));
        if (!exists) {
            session.getConflicts().add(new FieldConflict(
                    field.getFieldCode(),
                    field.getDescription(),
                    List.copyOf(field.getCandidates()),
                    null,
                    false,
                    reason,
                    "CONFIRMATION_REQUIRED"
            ));
        }
    }

    private void addUniqueWarning(ExtractedField f, String msg) {
        if (!f.getWarnings().contains(msg)) {
            f.getWarnings().add(msg);
        }
    }

    private String extractPin(String addr) {
        Matcher m = PIN_RE.matcher(addr);
        return m.find() ? m.group(1) : null;
    }

    private String extractLeadingNumberToken(String addr) {
        Matcher m = BUILDING_NO_RE.matcher(addr);
        if (m.find()) return m.group(1).toLowerCase(Locale.ROOT);
        Matcher lead = Pattern.compile("^\\s*([0-9]+)\\b").matcher(addr);
        return lead.find() ? lead.group(1) : null;
    }

    private java.util.Set<String> addressTokens(String norm) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (String t : norm.split("\\s+")) {
            if (t.isBlank() || t.equals("gj") || t.equals("gujarat") || t.equals("india")) continue;
            out.add(t);
        }
        return out;
    }

    private String normalizeLooseText(String s) {
        return s.toLowerCase(Locale.ROOT)
                .replaceAll("[,.;:/\\-]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private String maskPan(String pan) {
        if (pan == null || pan.length() != 10) return "***";
        return pan.substring(0, 2) + "******" + pan.substring(8);
    }
}

