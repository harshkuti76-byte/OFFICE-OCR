package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.BackgroundFactsDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.entity.SummaryEvidence;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Generates Row 27 FBACKGROUND' in banking proposal bullet-point style.
 * Adapts legal constitution dynamically, never substitutes GST registration date for establishment date,
 * calculates business age using Period.between(estDate, today[Asia/Kolkata]), and omits unverified claims.
 */
@Component
public class FirmBackgroundGenerator {

    private static final List<String> DEPENDENCIES = List.of(
            "FNAME'", "FRADD'", "FFADD'", "FACTIVITY'", "FGST'", "FGSTDATE'", "FPAN'", "FUDYAM'", "FUDYAMDATE'", "PROPNAME'"
    );

    private final SummaryTemplateRegistry templateRegistry;
    private final IndianCurrencyFormatter currencyFormatter;
    private final FieldNormalizationService normalizationService;
    private final SummaryEvidenceValidator validator;

    public FirmBackgroundGenerator(
            SummaryTemplateRegistry templateRegistry,
            IndianCurrencyFormatter currencyFormatter,
            FieldNormalizationService normalizationService,
            SummaryEvidenceValidator validator
    ) {
        this.templateRegistry = templateRegistry;
        this.currencyFormatter = currencyFormatter;
        this.normalizationService = normalizationService;
        this.validator = validator;
    }

    public Outcome generate(ProcessingSession session) {
        List<String> warnings = new ArrayList<>();
        String firmName = firstNonBlank(valueOf(session, "FNAME'"), session.getFirmNameResolved());
        String fradd = valueOf(session, "FRADD'");
        String ffadd = valueOf(session, "FFADD'");
        String factivity = valueOf(session, "FACTIVITY'");
        String fgst = valueOf(session, "FGST'");
        String fgstDate = valueOf(session, "FGSTDATE'");
        String fpan = valueOf(session, "FPAN'");
        String fudyam = valueOf(session, "FUDYAM'");
        String fudyamDate = valueOf(session, "FUDYAMDATE'");
        String propName = firstNonBlank(valueOf(session, "PROPNAME'"), session.getProprietorNameResolved());

        String constitution = null;
        String enterpriseType = null;
        String commencementDate = null;
        String businessExperience = null;
        String creditPurpose = null;
        String turnoverFy = null;
        String turnoverAmt = null;
        String turnoverDocType = null;

        Set<String> srcDocs = new LinkedHashSet<>();
        Set<Integer> pages = new LinkedHashSet<>();
        List<List<Double>> bboxes = new ArrayList<>();
        List<String> rawEvidence = new ArrayList<>();

        for (String dep : DEPENDENCIES) {
            ExtractedField f = session.getFields().get(dep);
            if (f == null) continue;
            if (("CONFLICT_PENDING".equals(f.getStatus()) || "INVALID".equals(f.getValidationStatus()) || "AMBIGUOUS".equals(f.getStatus()))
                    && (dep.equals("FNAME'") || dep.equals("FRADD'") || dep.equals("FACTIVITY'") || dep.equals("FGST'") || dep.equals("FPAN'"))) {
                warnings.add("Upstream field " + dep + " is unresolved (" + f.getStatus() + ").");
            }
            if (!f.getCandidates().isEmpty()) {
                FieldCandidate fc = f.getCandidates().get(0);
                SourceEvidence ev = fc.getEvidence();
                if (ev != null) {
                    if (ev.documentName() != null && !ev.documentName().isBlank()) srcDocs.add(ev.documentName());
                    if (ev.pageNumber() != null) pages.add(ev.pageNumber());
                    if (ev.boundingBox() != null && ev.boundingBox().size() == 4) bboxes.add(ev.boundingBox());
                    if (ev.supportingText() != null && !ev.supportingText().isBlank() && rawEvidence.size() < 20) {
                        rawEvidence.add(dep + ": " + ev.supportingText());
                    }
                }
            }
        }

        if (session.getBackgroundFacts() != null) {
            for (BackgroundFactsDto bf : session.getBackgroundFacts()) {
                if (bf == null) continue;
                if (constitution == null && bf.constitution() != null && !bf.constitution().isBlank()) {
                    constitution = cleanConstitution(bf.constitution());
                }
                if (enterpriseType == null && bf.establishmentInfo() != null && !bf.establishmentInfo().isBlank()) {
                    enterpriseType = bf.establishmentInfo().trim();
                }
                if (commencementDate == null && bf.commencementDate() != null && !bf.commencementDate().isBlank()) {
                    commencementDate = bf.commencementDate().trim();
                }
                if (businessExperience == null && bf.businessExperience() != null && !bf.businessExperience().isBlank()) {
                    businessExperience = bf.businessExperience().trim();
                }
                if (creditPurpose == null && bf.creditPurpose() != null && !bf.creditPurpose().isBlank()) {
                    creditPurpose = bf.creditPurpose().trim();
                }
                if (bf.financialYear() != null && !bf.financialYear().isBlank()) {
                    String amt = firstNonBlank(bf.turnoverAmount(), bf.salesTotal());
                    String formattedAmt = currencyFormatter.formatProposalRupees(amt, "INR");
                    if (turnoverAmt == null && formattedAmt != null) {
                        turnoverFy = bf.financialYear().trim();
                        turnoverAmt = formattedAmt;
                        turnoverDocType = bf.sourceDocumentType();
                    }
                }
                if (bf.sourceDocument() != null && !bf.sourceDocument().isBlank()) {
                    srcDocs.add(bf.sourceDocument());
                }
                if (bf.pageNumbers() != null) {
                    pages.addAll(bf.pageNumbers());
                }
            }
        }

        if (firmName == null && fradd == null && factivity == null && fgst == null && fudyam == null) {
            SummaryEvidence se = buildEvidence(null, srcDocs, pages, Map.of(), rawEvidence, bboxes, "MISSING", 0.0, warnings, null);
            return new Outcome(null, "MISSING_DATA", "MISSING", "PENDING_REVIEW", se, warnings);
        }

        // Actual establishment / commencement date ONLY (NEVER substitute GST registration date!)
        String estDateRaw = firstNonBlank(fudyamDate, commencementDate);
        LocalDate estLocalDate = estDateRaw != null ? normalizationService.parseUnambiguousDate(estDateRaw) : null;
        String estDateLong = estLocalDate != null ? templateRegistry.formatOrdinalLongDate(estLocalDate) : estDateRaw;
        Integer businessAgeYears = null;
        String calcMethod = null;
        if (estLocalDate != null) {
            LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
            if (!estLocalDate.isAfter(today)) {
                businessAgeYears = Period.between(estLocalDate, today).getYears();
                calcMethod = "Period.between(" + estLocalDate + ", " + today + "[Asia/Kolkata])";
            }
        }

        List<String> bullets = new ArrayList<>();

        // Bullet 1: Firm title, legal constitution, establishment date, proprietor leadership if Proprietorship
        StringBuilder b1 = new StringBuilder("• ");
        b1.append(firmName != null ? templateRegistry.formatFirmTitle(firmName) : "The borrower firm");
        if (constitution != null) {
            b1.append(" is a ").append(constitution).append(" concern");
        } else {
            b1.append(" is a business concern");
        }
        if (estDateLong != null) {
            b1.append(" established on ").append(estDateLong);
        }
        boolean isProprietorship = constitution != null && constitution.toLowerCase(Locale.ROOT).contains("propriet");
        if (isProprietorship && propName != null) {
            b1.append(", operating under the leadership of its proprietor, ").append(propName);
        }
        b1.append(".");
        bullets.add(b1.toString());

        // Bullet 2: Location & NIC verified business activity
        if (fradd != null && factivity != null) {
            String addrText = (ffadd != null && !ffadd.equalsIgnoreCase(fradd))
                    ? fradd + " (unit at " + ffadd + ")" : fradd;
            bullets.add("• Located at " + addrText + ", the enterprise is engaged in " + factivity + ".");
        } else if (fradd != null) {
            bullets.add("• Located at " + fradd + ".");
        } else if (factivity != null) {
            bullets.add("• The enterprise is engaged in " + factivity + ".");
        }

        // Bullet 3: Completed years of business operations
        if (businessAgeYears != null && businessAgeYears >= 1) {
            bullets.add("• The firm has completed "
                    + templateRegistry.pluralize(businessAgeYears, "year", "years")
                    + " of business operations as per available registration records.");
        }

        // Bullet 4: Verified additional registration / financial / experience facts
        List<String> addDetails = new ArrayList<>();
        boolean gstVerified = fgst != null || fgstDate != null;
        boolean udyamVerified = fudyam != null || fudyamDate != null;
        if (gstVerified && udyamVerified) {
            StringBuilder reg = new StringBuilder("The firm is registered under GST");
            if (fgstDate != null) reg.append(" (effective ").append(fgstDate).append(")");
            reg.append(" and Udyam");
            if (enterpriseType != null) reg.append(" as a ").append(enterpriseType).append(" enterprise");
            addDetails.add(reg.append(".").toString());
        } else if (gstVerified) {
            addDetails.add("The firm is registered under GST" + (fgstDate != null ? " (effective " + fgstDate + ")" : "") + ".");
        } else if (udyamVerified) {
            addDetails.add("The firm is registered under Udyam" + (enterpriseType != null ? " as a " + enterpriseType + " enterprise" : "") + ".");
        }
        if (turnoverFy != null && turnoverAmt != null) {
            String docLabel = turnoverDocType != null ? turnoverDocType.replace('_', ' ').toLowerCase(Locale.ROOT) : "financial record";
            addDetails.add("As per the uploaded " + docLabel + " for FY " + turnoverFy + ", reported turnover is " + turnoverAmt + ".");
        }
        if (businessExperience != null) {
            addDetails.add("Verified business experience record: " + businessExperience + ".");
        }
        if (!addDetails.isEmpty()) {
            bullets.add("• " + String.join(" ", addDetails));
        }

        // Bullet 5: Only emit proposed credit purpose if explicitly supplied/verified
        if (creditPurpose != null) {
            bullets.add("• The proposed credit facility is intended to support " + creditPurpose + ".");
        }

        String fullText = String.join("\n\n", bullets).trim();
        List<String> valErrors = validator.validateGeneratedText("FBACKGROUND'", fullText);
        warnings.addAll(valErrors);

        Map<String, String> supporting = new LinkedHashMap<>();
        putIfPresent(supporting, "Firm Name", firmName);
        putIfPresent(supporting, "Constitution", constitution);
        putIfPresent(supporting, "Enterprise Classification", enterpriseType);
        putIfPresent(supporting, "NIC-5 Activity", factivity);
        putIfPresent(supporting, "Registered Address", fradd);
        putIfPresent(supporting, "Establishment Date", estDateLong);
        if (businessAgeYears != null) supporting.put("Business Vintage", businessAgeYears + " years");
        putIfPresent(supporting, "GST Effective Date", fgstDate);
        putIfPresent(supporting, "Business Experience", businessExperience);
        putIfPresent(supporting, "Credit Purpose", creditPurpose);
        if (fpan != null && fpan.length() >= 10) {
            supporting.put("Firm PAN", fpan.substring(0, 2) + "******" + fpan.substring(fpan.length() - 2));
        }

        int present = (firmName != null ? 1 : 0) + (fradd != null ? 1 : 0) + (factivity != null ? 1 : 0)
                + (gstVerified ? 1 : 0) + (udyamVerified ? 1 : 0);
        double completeness = present / 5.0;

        boolean hasConflicts = warnings.stream().anyMatch(w -> w.startsWith("Upstream field "));
        String status = (hasConflicts || !valErrors.isEmpty() || firmName == null) ? "REVIEW_REQUIRED" : "GENERATED";
        String valStatus = (hasConflicts || !valErrors.isEmpty()) ? "NEEDS_REVIEW" : "VALIDATED";
        String verStatus = (hasConflicts || !valErrors.isEmpty() || !warnings.isEmpty()) ? "CONFIRMATION_REQUIRED" : "PENDING_REVIEW";

        SummaryEvidence se = buildEvidence(fullText, srcDocs, pages, supporting, rawEvidence, bboxes, valStatus, 0.0, warnings, calcMethod);
        double conf = validator.calculateSummaryConfidence(session, se, DEPENDENCIES, session.isFirmIdentityVerified(), completeness);
        se.setConfidenceScore(conf);
        return new Outcome(fullText, status, valStatus, verStatus, se, warnings);
    }

    private SummaryEvidence buildEvidence(
            String text,
            Set<String> docs,
            Set<Integer> pages,
            Map<String, String> supporting,
            List<String> rawEvidence,
            List<List<Double>> bboxes,
            String valStatus,
            double conf,
            List<String> warnings,
            String calcMethod
    ) {
        SummaryEvidence se = new SummaryEvidence();
        se.setFieldCode("FBACKGROUND'");
        se.setGeneratedText(text);
        se.setSourceDocuments(List.copyOf(docs));
        se.setSourcePageNumbers(List.copyOf(pages));
        se.setSupportingFacts(supporting);
        se.setRawEvidence(rawEvidence);
        se.setBoundingBoxes(bboxes);
        se.setSourceFieldDependencies(DEPENDENCIES);
        se.setValidationStatus(valStatus);
        se.setTemplateVersion(SummaryTemplateRegistry.TEMPLATE_VERSION);
        se.setGeneratedAt(Instant.now().toString());
        se.setConfidenceScore(conf);
        se.setCalculationMethod(calcMethod);
        se.setDataOrigin("OCR_EXTRACTED");
        se.setWarnings(warnings);
        return se;
    }

    private String cleanConstitution(String raw) {
        String c = raw.trim().replaceAll("[,.;]+$", "");
        if (c.toLowerCase(Locale.ROOT).equals("proprietary")) return "Proprietorship";
        return c;
    }

    private String valueOf(ProcessingSession session, String code) {
        ExtractedField ef = session.getFields().get(code);
        return (ef != null && ef.getValue() != null && !ef.getValue().isBlank()) ? ef.getValue().trim() : null;
    }

    private String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private void putIfPresent(Map<String, String> map, String key, String val) {
        if (val != null && !val.isBlank()) map.put(key, val);
    }
}

