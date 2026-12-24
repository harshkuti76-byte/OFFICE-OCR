package com.officeocr.extraction;

import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Resolves verified FirmIdentity from GST, Udyam, Commercial Credit Reports, and Audit documents.
 */
@Service
public class FirmIdentityService {

    public record FirmIdentity(
            String firmName,
            String gstin,
            String firmPan,
            String udyamNumber,
            String registeredAddress,
            String factoryAddress,
            List<String> sourceDocuments
    ) {}

    private final FieldNormalizationService normalizationService;

    public FirmIdentityService(FieldNormalizationService normalizationService) {
        this.normalizationService = normalizationService;
    }

    public FirmIdentity resolveFromDocuments(InternalJobResultDto ocrResult) {
        if (ocrResult == null || ocrResult.documents() == null) {
            return new FirmIdentity(null, null, null, null, null, null, List.of());
        }
        String firmName = null;
        String gstin = null;
        String firmPan = null;
        String udyam = null;
        String regAddr = null;
        String facAddr = null;
        List<String> sources = new ArrayList<>();

        for (InternalDocumentResultDto doc : ocrResult.documents()) {
            String dtype = doc.documentType() == null ? "" : doc.documentType();
            boolean isFirmSource = dtype.equals("GST_CERTIFICATE")
                    || dtype.equals("UDYAM_CERTIFICATE")
                    || dtype.equals("COMMERCIAL_CIBIL")
                    || dtype.equals("COMMERCIAL_CRIF")
                    || dtype.equals("AUDIT_REPORT")
                    || dtype.equals("SALES_REGISTER");
            if (!isFirmSource || doc.candidates() == null) {
                continue;
            }
            for (SemanticCandidateDto c : doc.candidates()) {
                String val = normalizationService.normalizeWhitespace(c.value());
                if (val.isEmpty()) continue;
                switch (c.semanticField()) {
                    case "FIRM_NAME" -> {
                        if (val.toLowerCase(java.util.Locale.ROOT).startsWith("additional trade name")) {
                            break;
                        }
                        if (firmName == null || "GST_CERTIFICATE".equals(dtype)) {
                            firmName = val;
                            addSource(sources, doc.filename());
                        }
                    }
                    case "FIRM_GSTIN" -> {
                        String norm = normalizationService.normalizeIdentifier(val);
                        if (gstin == null || "GST_CERTIFICATE".equals(dtype)) {
                            gstin = norm;
                            addSource(sources, doc.filename());
                        }
                    }
                    case "FIRM_PAN" -> {
                        String norm = normalizationService.normalizeIdentifier(val);
                        if (firmPan == null || "GST_CERTIFICATE".equals(dtype)) {
                            firmPan = norm;
                            addSource(sources, doc.filename());
                        }
                    }
                    case "FIRM_UDYAM" -> {
                        udyam = normalizationService.normalizeIdentifier(val);
                        addSource(sources, doc.filename());
                    }
                    case "FIRM_REG_ADDRESS" -> {
                        if (regAddr == null || "GST_CERTIFICATE".equals(dtype)) {
                            regAddr = val;
                            addSource(sources, doc.filename());
                        }
                    }
                    case "FIRM_FACTORY_ADDRESS" -> {
                        if (facAddr == null || "GST_CERTIFICATE".equals(dtype)) {
                            facAddr = val;
                            addSource(sources, doc.filename());
                        }
                    }
                    default -> {}
                }
            }
        }
        return new FirmIdentity(firmName, gstin, firmPan, udyam, regAddr, facAddr, List.copyOf(sources));
    }

    private void addSource(List<String> sources, String fn) {
        if (fn != null && !sources.contains(fn)) {
            sources.add(fn);
        }
    }

    public String normalizeFirmName(String raw) {
        if (raw == null) return "";
        String clean = raw.toUpperCase(java.util.Locale.ROOT)
                .replaceAll("^M\\s*/\\s*S\\.?\\s+", "")
                .replaceAll("[^A-Z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        clean = clean.replaceAll("\\b(?:PRIVATE LIMITED|PVT LTD|LIMITED|LTD|LLP|ENTERPRISES|ENTERPRISE|COMPANY|CO)\\b", "")
                .replaceAll("\\s+", " ")
                .trim();
        return clean;
    }

    public boolean firmNamesEquivalent(String a, String b) {
        String na = normalizeFirmName(a);
        String nb = normalizeFirmName(b);
        if (na.isEmpty() || nb.isEmpty()) return false;
        if (na.equals(nb)) return true;
        String[] ta = na.split(" ");
        String[] tb = nb.split(" ");
        if (ta.length != tb.length) return false;
        int matched = 0;
        for (int i = 0; i < ta.length; i++) {
            if (ta[i].equals(tb[i]) || (Math.min(ta[i].length(), tb[i].length()) >= 5 && editDistance(ta[i], tb[i]) <= 1)) {
                matched++;
            }
        }
        return matched == ta.length;
    }

    private int editDistance(String a, String b) {
        int[][] dp = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) dp[i][0] = i;
        for (int j = 0; j <= b.length(); j++) dp[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
            }
        }
        return dp[a.length()][b.length()];
    }
}

