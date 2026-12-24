package com.officeocr.extraction;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class ProprietorIdentityService {

    public record ProprietorIdentity(
            String fullName,
            String fatherName,
            String pan,
            LocalDate dob,
            String aadhaar,
            String residentialAddress,
            boolean verifiedAgainstFirm,
            boolean aadhaarMatchesPan,
            String aadhaarMismatchReason,
            List<String> sourceDocuments
    ) {
        public ProprietorIdentity(
                String fullName,
                String pan,
                LocalDate dob,
                String aadhaar,
                String residentialAddress,
                List<String> sourceDocuments
        ) {
            this(fullName, null, pan, dob, aadhaar, residentialAddress, false, true, null, sourceDocuments);
        }

        public ProprietorIdentity(
                String fullName,
                String fatherName,
                String pan,
                LocalDate dob,
                String aadhaar,
                String residentialAddress,
                boolean verifiedAgainstFirm,
                List<String> sourceDocuments
        ) {
            this(fullName, fatherName, pan, dob, aadhaar, residentialAddress, verifiedAgainstFirm, true, null, sourceDocuments);
        }
    }

    public enum MatchStatus {
        MATCHED,
        MISMATCH,
        UNVERIFIED,
        COMMERCIAL_SCOPE
    }

    public record IdentityMatchResult(MatchStatus status, String reason) {}

    private final FieldNormalizationService normalizationService;

    public ProprietorIdentityService(FieldNormalizationService normalizationService) {
        this.normalizationService = normalizationService;
    }

    public ProprietorIdentity resolveFromDocuments(InternalJobResultDto ocrResult) {
        return resolveFromDocuments(ocrResult, null);
    }

    public ProprietorIdentity resolveFromDocuments(
            InternalJobResultDto ocrResult,
            FirmIdentityService.FirmIdentity firmIdentity
    ) {
        if (ocrResult == null || ocrResult.documents() == null) {
            return new ProprietorIdentity(null, null, null, null, null, null, false, true, null, List.of());
        }
        String nameFromPan = null;
        String nameFromAadhaar = null;
        String nameFallback = null;
        String fatherFromPan = null;
        String pan = null;
        LocalDate dobFromPan = null;
        LocalDate dobFromAadhaar = null;
        String aadhaar = null;
        String address = null;
        List<String> docs = new ArrayList<>();

        String firmIndPan = (firmIdentity != null && firmIdentity.firmPan() != null
                && firmIdentity.firmPan().matches("[A-Z]{3}P[A-Z][0-9]{4}[A-Z]"))
                ? firmIdentity.firmPan().toUpperCase(Locale.ROOT)
                : null;
        boolean panMatchedFirm = false;

        for (InternalDocumentResultDto doc : ocrResult.documents()) {
            String dtype = doc.documentType() == null ? "" : doc.documentType();
            boolean isKyc = dtype.equals("PAN_CARD") || dtype.equals("AADHAAR_CARD") || dtype.equals("COMBINED_PAN_AADHAAR");
            boolean isSupportingOwner = dtype.equals("UDYAM_CERTIFICATE") || dtype.equals("GST_CERTIFICATE") || dtype.equals("AUDIT_REPORT");
            if (!isKyc && !isSupportingOwner) {
                continue;
            }
            if (doc.candidates() == null) continue;
            // If this KYC doc carries a PAN that contradicts the verified sole-proprietorship firm PAN, skip it (e.g. unlabeled guarantor PAN)
            String docPan = findCandidateVal(doc, "PROP_PAN");
            if (firmIndPan != null && docPan != null && !docPan.isBlank()
                    && !docPan.equalsIgnoreCase(firmIndPan)
                    && editDistance(docPan.toUpperCase(Locale.ROOT), firmIndPan) > 1) {
                continue;
            }
            for (SemanticCandidateDto c : doc.candidates()) {
                String cDocType = c.documentType() != null ? c.documentType() : dtype;
                switch (c.semanticField()) {
                    case "PROP_PAN" -> {
                        String normPan = normalizationService.normalizeIdentifier(c.value());
                        boolean matchesFirm = firmIndPan != null && normPan != null && normPan.equalsIgnoreCase(firmIndPan);
                        if (matchesFirm || (!panMatchedFirm && (pan == null || "PAN_CARD".equals(cDocType)))) {
                            pan = normPan;
                            if (matchesFirm) panMatchedFirm = true;
                            if (!docs.contains(doc.filename())) docs.add(doc.filename());
                        }
                    }
                    case "PROP_NAME" -> {
                        String nm = normalizationService.normalizeWhitespace(c.value());
                        if ("PAN_CARD".equals(cDocType)) {
                            nameFromPan = nm;
                            if (!docs.contains(doc.filename())) docs.add(doc.filename());
                        } else if ("AADHAAR_CARD".equals(cDocType)) {
                            if (nameFromAadhaar == null) nameFromAadhaar = nm;
                            if (!docs.contains(doc.filename())) docs.add(doc.filename());
                        } else if (nameFallback == null) {
                            nameFallback = nm;
                            if (!docs.contains(doc.filename())) docs.add(doc.filename());
                        }
                    }
                    case "PROP_FATHER_NAME" -> {
                        if ("PAN_CARD".equals(cDocType) || fatherFromPan == null) {
                            fatherFromPan = normalizationService.normalizeWhitespace(c.value());
                            if (!docs.contains(doc.filename())) docs.add(doc.filename());
                        }
                    }
                    case "PROP_DOB" -> {
                        LocalDate parsed = normalizationService.parseUnambiguousDate(c.value());
                        if (parsed != null) {
                            if ("PAN_CARD".equals(cDocType) && dobFromPan == null) {
                                dobFromPan = parsed;
                            } else if ("AADHAAR_CARD".equals(cDocType) && dobFromAadhaar == null) {
                                dobFromAadhaar = parsed;
                            }
                        }
                    }
                    case "PROP_AADHAAR" -> {
                        if (aadhaar == null) aadhaar = c.value();
                    }
                    case "PROP_ADDRESS" -> {
                        if (address == null) address = c.value();
                    }
                    default -> {}
                }
            }
        }
        // Fallback: if KYC PAN/Aadhaar was unreadable, recover proprietor name from personal bureau report matching sole-prop firm PAN
        if (nameFromPan == null && nameFromAadhaar == null && nameFallback == null && firmIndPan != null) {
            for (InternalDocumentResultDto doc : ocrResult.documents()) {
                String dtype = doc.documentType() == null ? "" : doc.documentType();
                if (!dtype.startsWith("PERSONAL_")) continue;
                String rPan = findCandidateVal(doc, "PROP_PAN");
                if (rPan == null && doc.creditReportFacts() != null && !doc.creditReportFacts().isEmpty()) {
                    rPan = doc.creditReportFacts().get(0).subjectPan();
                }
                if (rPan != null && (rPan.equalsIgnoreCase(firmIndPan) || editDistance(rPan.toUpperCase(Locale.ROOT), firmIndPan) <= 1)) {
                    String rName = findCandidateVal(doc, "PROP_NAME");
                    if (rName == null && doc.creditReportFacts() != null && !doc.creditReportFacts().isEmpty()) {
                        rName = doc.creditReportFacts().get(0).subjectName();
                    }
                    if (rName != null && com.officeocr.personal.PersonalInfoExtractionService.isPlausiblePersonName(rName)) {
                        nameFallback = normalizationService.normalizeWhitespace(rName);
                        if (pan == null) pan = firmIndPan;
                        if (!docs.contains(doc.filename())) docs.add(doc.filename());
                        break;
                    }
                }
            }
        }
        String resolvedName = nameFromPan != null ? nameFromPan : (nameFromAadhaar != null ? nameFromAadhaar : nameFallback);
        LocalDate resolvedDob = dobFromPan != null ? dobFromPan : dobFromAadhaar;

        // Cross-check PAN vs Aadhaar cardholder identity so two different individuals are never merged
        boolean aadhaarMatchesPan = true;
        String aadhaarMismatchReason = null;
        if (nameFromPan != null && nameFromAadhaar != null && !namesMatch(nameFromPan, nameFromAadhaar)) {
            aadhaarMatchesPan = false;
            aadhaarMismatchReason = "Aadhaar cardholder '" + nameFromAadhaar + "' does not match PAN cardholder '" + nameFromPan + "'";
        } else if ((nameFromPan == null || nameFromAadhaar == null) && dobFromPan != null && dobFromAadhaar != null && !dobFromPan.equals(dobFromAadhaar)) {
            aadhaarMatchesPan = false;
            aadhaarMismatchReason = "Aadhaar DOB does not match PAN DOB";
        }
        if (!aadhaarMatchesPan) {
            aadhaar = null;
            address = null;
        }

        boolean firmVerified = false;
        if (firmIdentity != null) {
            if (pan != null && firmIdentity.firmPan() != null && pan.equalsIgnoreCase(firmIdentity.firmPan())) {
                firmVerified = true;
            } else if (resolvedName != null && nameFallback != null && namesMatch(resolvedName, nameFallback)) {
                firmVerified = true;
            }
        }
        return new ProprietorIdentity(
                resolvedName, fatherFromPan, pan, resolvedDob, aadhaar, address,
                firmVerified, aadhaarMatchesPan, aadhaarMismatchReason, List.copyOf(docs)
        );
    }

    public IdentityMatchResult verifyPersonalCreditReport(
            ProprietorIdentity prop,
            InternalDocumentResultDto doc,
            CreditReportFactsDto facts
    ) {
        if (facts != null && "COMMERCIAL".equalsIgnoreCase(facts.reportScope())) {
            return new IdentityMatchResult(MatchStatus.COMMERCIAL_SCOPE, "Commercial bureau report excluded from personal fields");
        }
        String docType = doc != null && doc.documentType() != null ? doc.documentType() : "";
        if (docType.startsWith("COMMERCIAL_")) {
            return new IdentityMatchResult(MatchStatus.COMMERCIAL_SCOPE, "Commercial document type excluded from personal fields");
        }

        // If no PAN or name extracted from KYC/proprietor sources at all, cannot refute; allow only if personal scope
        if ((prop == null || (prop.pan() == null && prop.fullName() == null))) {
            return new IdentityMatchResult(MatchStatus.UNVERIFIED, "No proprietor KYC baseline uploaded");
        }

        String reportPan = facts != null && facts.subjectPan() != null && !facts.subjectPan().contains("*")
                ? normalizationService.normalizeIdentifier(facts.subjectPan())
                : findCandidateVal(doc, "PROP_PAN");
        String reportName = facts != null && facts.subjectName() != null
                ? facts.subjectName()
                : findCandidateVal(doc, "PROP_NAME");
        LocalDate reportDob = facts != null && facts.subjectDob() != null
                ? normalizationService.parseUnambiguousDate(facts.subjectDob())
                : null;

        // 1. PAN strongest signal (with 1-char OCR tolerance ONLY when full proprietor name matches)
        if (prop.pan() != null && reportPan != null && !reportPan.isBlank() && !reportPan.contains("*")) {
            if (prop.pan().equalsIgnoreCase(reportPan)) {
                return new IdentityMatchResult(MatchStatus.MATCHED, "Verified via proprietor PAN");
            }
            if (prop.pan().length() == 10 && reportPan.length() == 10
                    && editDistance(prop.pan().toUpperCase(Locale.ROOT), reportPan.toUpperCase(Locale.ROOT)) == 1
                    && prop.fullName() != null && reportName != null && !reportName.isBlank()
                    && namesMatch(prop.fullName(), reportName)) {
                return new IdentityMatchResult(MatchStatus.MATCHED, "Verified via proprietor name and 1-char OCR-tolerant PAN");
            }
            return new IdentityMatchResult(MatchStatus.MISMATCH, "Report PAN does not match proprietor PAN");
        }

        // 2. DOB contradiction check
        if (prop.dob() != null && reportDob != null && !prop.dob().equals(reportDob)) {
            return new IdentityMatchResult(MatchStatus.MISMATCH, "Report DOB does not match proprietor DOB");
        }

        // 3. Name similarity check (supports reordered tokens, concatenated OCR tokens, minor OCR errors)
        if (prop.fullName() != null && reportName != null && !reportName.isBlank()) {
            if (namesMatch(prop.fullName(), reportName)) {
                return new IdentityMatchResult(MatchStatus.MATCHED,
                        prop.dob() != null && prop.dob().equals(reportDob) ? "Verified via name and DOB" : "Verified via normalized name match");
            }
            return new IdentityMatchResult(MatchStatus.MISMATCH,
                    "Report subject name '" + reportName + "' does not match proprietor '" + prop.fullName() + "'");
        }

        return new IdentityMatchResult(MatchStatus.UNVERIFIED, "Personal report lacked matching PAN or subject name");
    }

    private String findCandidateVal(InternalDocumentResultDto doc, String semanticField) {
        if (doc == null || doc.candidates() == null) return null;
        return doc.candidates().stream()
                .filter(c -> semanticField.equals(c.semanticField()))
                .map(SemanticCandidateDto::value)
                .findFirst()
                .orElse(null);
    }

    public boolean namesMatch(String a, String b) {
        Set<String> ta = normalizeNameTokens(a);
        Set<String> tb = normalizeNameTokens(b);
        if (ta.isEmpty() || tb.isEmpty()) return false;

        // Concatenated OCR name without spaces (e.g. ASHOXBHAIKABABHAISANKHAT vs SANKHAT ASHOKBHAI KABABHAI)
        if (ta.size() == 1 && tb.size() >= 2) {
            String single = ta.iterator().next();
            if (single.length() >= 10) {
                return concatenatedTokensMatch(single, tb);
            }
        }
        if (tb.size() == 1 && ta.size() >= 2) {
            String single = tb.iterator().next();
            if (single.length() >= 10) {
                return concatenatedTokensMatch(single, ta);
            }
        }

        int matches = 0;
        for (String x : ta) {
            for (String y : tb) {
                if (tokensEquivalent(x, y)) {
                    matches++;
                    break;
                }
            }
        }
        int minSize = Math.min(ta.size(), tb.size());
        if (minSize == 1) {
            return matches == 1;
        }
        // Require full coverage of the shorter token set (>= 2 tokens) so surname-only or partial spouse overlaps fail
        return matches >= 2 && matches == minSize;
    }

    private boolean tokensEquivalent(String x, String y) {
        if (x.equals(y)) return true;
        if (x.length() >= 3 && y.length() >= 3 && (x.startsWith(y) || y.startsWith(x))) return true;
        if ((x.length() == 1 && y.startsWith(x)) || (y.length() == 1 && x.startsWith(y))) return true;
        int minLen = Math.min(x.length(), y.length());
        int maxDist = minLen >= 8 ? 2 : 1;
        return minLen >= 4 && editDistance(x, y) <= maxDist;
    }

    private boolean concatenatedTokensMatch(String concat, Set<String> multiTokens) {
        int matched = 0;
        int matchedChars = 0;
        for (String tok : multiTokens) {
            if (fuzzyContainsToken(concat, tok)) {
                matched++;
                matchedChars += tok.length();
            }
        }
        return matched >= 2
                && matched == multiTokens.size()
                && matchedChars >= (int) Math.floor(concat.length() * 0.72);
    }

    private boolean fuzzyContainsToken(String concat, String tok) {
        if (tok.isEmpty()) return false;
        if (tok.length() == 1) return concat.startsWith(tok);
        if (concat.contains(tok)) return true;
        if (tok.length() < 4) return false;
        int maxDist = tok.length() >= 8 ? 2 : 1;
        int tLen = tok.length();
        for (int wLen = Math.max(4, tLen - 1); wLen <= Math.min(concat.length(), tLen + 1); wLen++) {
            for (int i = 0; i <= concat.length() - wLen; i++) {
                String sub = concat.substring(i, i + wLen);
                if (editDistance(sub, tok) <= maxDist) {
                    return true;
                }
            }
        }
        return false;
    }

    private Set<String> normalizeNameTokens(String raw) {
        String clean = raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z\\s]", " ").replaceAll("\\s+", " ").trim();
        Set<String> stop = Set.of("MR", "MRS", "MS", "SHRI", "SMT", "KUMARI", "MISS", "DR");
        Set<String> out = new HashSet<>();
        Arrays.stream(clean.split(" "))
                .filter(t -> !t.isBlank() && !stop.contains(t))
                .forEach(out::add);
        return out;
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

