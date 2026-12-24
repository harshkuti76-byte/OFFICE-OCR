package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.BackgroundFactsDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.entity.SummaryEvidence;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Generates Row 50 PROPBACKGROUND' in banking proposal bullet-point style.
 * Never confuses father's name with proprietor's name, never exposes complete PAN/Aadhaar,
 * and omits unsupported claims about experience or financial discipline.
 */
@Component
public class ProprietorBackgroundGenerator {

    private static final List<String> DEPENDENCIES = List.of(
            "PROPNAME'", "PROPFANAME'", "PROPADD'", "PROPDOB'", "PROPAGE'", "PROPQUALIFICATION'", "FNAME'", "FRADD'"
    );

    private final SummaryTemplateRegistry templateRegistry;
    private final SummaryEvidenceValidator validator;

    public ProprietorBackgroundGenerator(
            SummaryTemplateRegistry templateRegistry,
            SummaryEvidenceValidator validator
    ) {
        this.templateRegistry = templateRegistry;
        this.validator = validator;
    }

    public Outcome generate(ProcessingSession session) {
        List<String> warnings = new ArrayList<>();
        String propName = firstNonBlank(valueOf(session, "PROPNAME'"), session.getProprietorNameResolved());
        String age = valueOf(session, "PROPAGE'");
        String dob = valueOf(session, "PROPDOB'");
        String firmName = firstNonBlank(valueOf(session, "FNAME'"), session.getFirmNameResolved());
        String firmAddr = valueOf(session, "FRADD'");
        String propAddr = valueOf(session, "PROPADD'");
        ExtractedField qualField = session.getFields().get("PROPQUALIFICATION'");
        String qualification = valueOf(session, "PROPQUALIFICATION'");

        String constitution = null;
        String verifiedExperience = null;
        if (session.getBackgroundFacts() != null) {
            for (BackgroundFactsDto bf : session.getBackgroundFacts()) {
                if (bf == null) continue;
                if (constitution == null && bf.constitution() != null && !bf.constitution().isBlank()) {
                    constitution = bf.constitution().trim();
                }
                if (verifiedExperience == null && bf.businessExperience() != null && !bf.businessExperience().isBlank()) {
                    verifiedExperience = bf.businessExperience().trim();
                }
            }
        }

        Set<String> srcDocs = new LinkedHashSet<>();
        Set<Integer> pages = new LinkedHashSet<>();
        List<List<Double>> bboxes = new ArrayList<>();
        List<String> rawEvidence = new ArrayList<>();

        for (String dep : DEPENDENCIES) {
            ExtractedField f = session.getFields().get(dep);
            if (f == null) continue;
            if (("CONFLICT_PENDING".equals(f.getStatus()) || "INVALID".equals(f.getValidationStatus()) || "AMBIGUOUS".equals(f.getStatus()))
                    && (dep.equals("PROPNAME'") || dep.equals("PROPDOB'"))) {
                warnings.add("Upstream field " + dep + " is unresolved (" + f.getStatus() + ").");
            }
            if (!f.getCandidates().isEmpty()) {
                FieldCandidate fc = f.getCandidates().get(0);
                SourceEvidence ev = fc.getEvidence();
                if (ev != null) {
                    if (ev.documentName() != null && !ev.documentName().isBlank() && !"Configured Default".equals(ev.documentName())) {
                        srcDocs.add(ev.documentName());
                    }
                    if (ev.pageNumber() != null) pages.add(ev.pageNumber());
                    if (ev.boundingBox() != null && ev.boundingBox().size() == 4) bboxes.add(ev.boundingBox());
                    if (ev.supportingText() != null && !ev.supportingText().isBlank() && rawEvidence.size() < 20) {
                        rawEvidence.add(dep + ": " + ev.supportingText());
                    }
                }
            }
        }

        boolean hasQualDefaultUnconfirmed = false;
        if (qualification != null && qualField != null && !qualField.getCandidates().isEmpty()) {
            SourceEvidence qEv = qualField.getCandidates().get(0).getEvidence();
            if (qEv != null && "USER_CONFIGURED_DEFAULT".equals(qEv.extractionMethod())
                    && !"APPROVED".equalsIgnoreCase(qualField.getEmployeeVerificationStatus())) {
                hasQualDefaultUnconfirmed = true;
                warnings.add("Educational qualification ('" + qualification + "') is a configured default and requires employee confirmation.");
            }
        }

        if (propName == null && propAddr == null && age == null) {
            SummaryEvidence se = buildEvidence(null, srcDocs, pages, Map.of(), rawEvidence, bboxes, "MISSING", 0.0, warnings, null);
            return new Outcome(null, "MISSING_DATA", "MISSING", "PENDING_REVIEW", se, warnings);
        }

        String rolePhrase = resolveRolePhrase(constitution);
        List<String> bullets = new ArrayList<>();

        // Bullet 1: {proprietorName}, aged {age} years, is the proprietor of M/s {firmName}, operating from {firmAddress}.
        StringBuilder b1 = new StringBuilder("• ");
        b1.append(propName != null ? propName : "The proprietor");
        if (age != null) {
            b1.append(", aged ").append(age).append(" years");
        }
        b1.append(", ").append(rolePhrase).append(" ");
        b1.append(firmName != null ? templateRegistry.formatFirmTitle(firmName) : "the borrowing concern");
        if (firmAddr != null) {
            b1.append(", operating from ").append(firmAddr);
        }
        b1.append(".");
        bullets.add(b1.toString());

        // Bullet 2: Residential address
        ExtractedField addrField = session.getFields().get("PROPADD'");
        if (propAddr != null && addrField != null && !"INVALID".equals(addrField.getValidationStatus())) {
            bullets.add("• The proprietor resides at " + propAddr + ".");
        } else if (propAddr == null) {
            warnings.add("Proprietor residential address (PROPADD') unavailable.");
        }

        // Bullet 3: Verified qualification and/or verified experience (only when supported)
        List<String> qualExpParts = new ArrayList<>();
        if (qualification != null) {
            qualExpParts.add("The recorded educational qualification is " + qualification + ".");
        }
        if (verifiedExperience != null) {
            qualExpParts.add("Verified business experience: " + verifiedExperience + ".");
        }
        if (!qualExpParts.isEmpty()) {
            bullets.add("• " + String.join(" ", qualExpParts));
        }

        String fullText = String.join("\n\n", bullets).trim();
        List<String> valErrors = validator.validateGeneratedText("PROPBACKGROUND'", fullText);
        warnings.addAll(valErrors);

        Map<String, String> supporting = new LinkedHashMap<>();
        putIfPresent(supporting, "Proprietor Name", propName);
        putIfPresent(supporting, "Date of Birth", dob);
        if (age != null) supporting.put("Age", age + " years");
        putIfPresent(supporting, "Residential Address", propAddr);
        putIfPresent(supporting, "Firm Address", firmAddr);
        putIfPresent(supporting, "Educational Qualification", qualification);
        putIfPresent(supporting, "Qualification Source", hasQualDefaultUnconfirmed ? "CONFIGURED_DEFAULT (Confirmation Required)" : "CONFIRMED");
        putIfPresent(supporting, "Business Experience", verifiedExperience);
        putIfPresent(supporting, "Associated Firm", firmName);

        int present = (propName != null ? 1 : 0) + (age != null ? 1 : 0) + (propAddr != null ? 1 : 0) + (firmName != null ? 1 : 0);
        double completeness = present / 4.0;

        boolean hasConflicts = warnings.stream().anyMatch(w -> w.startsWith("Upstream field "));
        String status = (hasConflicts || !valErrors.isEmpty() || propName == null) ? "REVIEW_REQUIRED" : "GENERATED";
        String valStatus = (hasConflicts || !valErrors.isEmpty()) ? "NEEDS_REVIEW" : (hasQualDefaultUnconfirmed ? "NEEDS_REVIEW" : "VALIDATED");
        String verStatus = (hasConflicts || !valErrors.isEmpty() || hasQualDefaultUnconfirmed || !warnings.isEmpty())
                ? "CONFIRMATION_REQUIRED" : "PENDING_REVIEW";

        String calcMethod = age != null ? "Age calculated via Period.between(PROPDOB', today[Asia/Kolkata])" : null;
        SummaryEvidence se = buildEvidence(fullText, srcDocs, pages, supporting, rawEvidence, bboxes, valStatus, 0.0, warnings, calcMethod);
        double conf = validator.calculateSummaryConfidence(session, se, DEPENDENCIES, session.isProprietorIdentityVerified(), completeness);
        se.setConfidenceScore(conf);
        return new Outcome(fullText, status, valStatus, verStatus, se, warnings);
    }

    private String resolveRolePhrase(String constitution) {
        if (constitution != null) {
            String low = constitution.toLowerCase(Locale.ROOT);
            if (low.contains("partner")) return "is a partner of";
            if (low.contains("llp")) return "is a designated partner of";
            if (low.contains("private") || low.contains("public") || low.contains("company") || low.contains("limited")) {
                return "is a director / key person of";
            }
        }
        return "is the proprietor of";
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
        se.setFieldCode("PROPBACKGROUND'");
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

