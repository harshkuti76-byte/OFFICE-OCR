package com.officeocr.validation;

import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Field-specific authoritative source priority ranking (Section 23).
 * Never uses one global source order across unrelated fields.
 */
@Service
public class SourcePriorityEngine {

    private static final Map<String, Map<String, Integer>> FIELD_SOURCE_PRIORITIES = Map.ofEntries(
            Map.entry("PROPNAME'", Map.of("PAN_CARD", 100, "AADHAAR_CARD", 80, "GST_CERTIFICATE", 70, "UDYAM_CERTIFICATE", 65)),
            Map.entry("PROPFANAME'", Map.of("PAN_CARD", 100)),
            Map.entry("PROPDOB'", Map.of("PAN_CARD", 100, "AADHAAR_CARD", 75)),
            Map.entry("PROPPAN'", Map.of("PAN_CARD", 100, "GST_CERTIFICATE", 75)),
            Map.entry("PROPADD'", Map.of("AADHAAR_CARD", 100, "AADHAAR_BACK", 100)),
            Map.entry("PROPADHAR'", Map.of("AADHAAR_CARD", 100, "AADHAAR_FRONT", 100, "AADHAAR_BACK", 90)),
            Map.entry("FGST'", Map.of("GST_CERTIFICATE", 100, "UDYAM_CERTIFICATE", 60, "COMMERCIAL_CRIF", 55)),
            Map.entry("FGSTDATE'", Map.of("GST_CERTIFICATE", 100)),
            Map.entry("FRADD'", Map.of("GST_CERTIFICATE", 100, "UDYAM_CERTIFICATE", 75)),
            Map.entry("FFADD'", Map.of("GST_CERTIFICATE", 100, "UDYAM_CERTIFICATE", 75)),
            Map.entry("FUDYAM'", Map.of("UDYAM_CERTIFICATE", 100)),
            Map.entry("FUDYAMDATE'", Map.of("UDYAM_CERTIFICATE", 100)),
            Map.entry("FACTIVITY'", Map.of("UDYAM_CERTIFICATE", 100, "GST_CERTIFICATE", 65)),
            Map.entry("FCCIBIL'", Map.of("COMMERCIAL_CIBIL", 100)),
            Map.entry("FCDATE'", Map.of("COMMERCIAL_CIBIL", 100)),
            Map.entry("FCRIF'", Map.of("COMMERCIAL_CRIF", 100)),
            Map.entry("FCRIFDATE'", Map.of("COMMERCIAL_CRIF", 100)),
            Map.entry("PCIBIL'", Map.of("PERSONAL_CIBIL", 100)),
            Map.entry("PCIBILDATE'", Map.of("PERSONAL_CIBIL", 100)),
            Map.entry("PCRIF'", Map.of("PERSONAL_CRIF", 100)),
            Map.entry("PCRIFDATE'", Map.of("PERSONAL_CRIF", 100)),
            Map.entry("FNAME'", Map.of("GST_CERTIFICATE", 100, "UDYAM_CERTIFICATE", 90, "COMMERCIAL_CRIF", 75, "COMMERCIAL_CIBIL", 70, "SUPPORTING_DOCUMENT", 55)),
            Map.entry("FPAN'", Map.of("GST_CERTIFICATE", 100, "UDYAM_CERTIFICATE", 85, "COMMERCIAL_CIBIL", 70, "COMMERCIAL_CRIF", 70, "AUDIT_REPORT", 65)),
            Map.entry("FMOBNO'", Map.of("UDYAM_CERTIFICATE", 95, "GST_CERTIFICATE", 90, "SUPPORTING_DOCUMENT", 60)),
            Map.entry("FEMAILID'", Map.of("UDYAM_CERTIFICATE", 95, "GST_CERTIFICATE", 90, "SUPPORTING_DOCUMENT", 60))
    );

    public int priorityOf(String fieldCode, String documentType) {
        if (fieldCode == null || documentType == null) {
            return 40;
        }
        Map<String, Integer> priorities = FIELD_SOURCE_PRIORITIES.get(fieldCode.toUpperCase(Locale.ROOT));
        if (priorities == null) {
            return 50;
        }
        String normDoc = documentType.trim().toUpperCase(Locale.ROOT);
        if (priorities.containsKey(normDoc)) {
            return priorities.get(normDoc);
        }
        if ("COMBINED_PAN_AADHAAR".equals(normDoc)) {
            return priorities.getOrDefault("PAN_CARD", priorities.getOrDefault("AADHAAR_CARD", 70));
        }
        return 30;
    }

    public boolean isPrimarySource(String fieldCode, String documentType) {
        return priorityOf(fieldCode, documentType) >= 95;
    }
}

