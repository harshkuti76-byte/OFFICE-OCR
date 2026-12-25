package com.officeocr.conflict;

import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.FieldConflict;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.extraction.AddressNormalizationService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.FirmIdentityService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.validation.CrossDocumentVerificationService;
import com.officeocr.validation.FieldValidationService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class CandidateMergeService {

    private final FieldRegistryService registryService;
    private final CrossDocumentVerificationService crossDocService;
    private final boolean factoryAddressFollowsRegistered;

    @Autowired
    public CandidateMergeService(
            FieldRegistryService registryService,
            CrossDocumentVerificationService crossDocService,
            @Value("${officeocr.validation.factory-address-follows-registered:true}") boolean factoryAddressFollowsRegistered
    ) {
        this.registryService = registryService;
        this.crossDocService = crossDocService;
        this.factoryAddressFollowsRegistered = factoryAddressFollowsRegistered;
    }

    public CandidateMergeService(FieldRegistryService registryService) {
        this(
                registryService,
                new CrossDocumentVerificationService(
                        new FirmIdentityService(new FieldNormalizationService()),
                        new FieldValidationService(new FieldNormalizationService(), new AddressNormalizationService())
                ),
                false
        );
    }

    public void mergeAndDetectConflicts(ProcessingSession session) {
        long mergeStartNs = System.nanoTime();
        session.getConflicts().clear();

        List<String> preservedFactoryWarnings = new ArrayList<>();
        ExtractedField preFfadd = session.getFields().get("FFADD'");
        if (preFfadd != null && preFfadd.getWarnings() != null) {
            for (String w : preFfadd.getWarnings()) {
                if (w != null && w.startsWith("Separate factory address found")) {
                    preservedFactoryWarnings.add(w);
                }
            }
        }

        boolean allDocsFailed = !session.getDocuments().isEmpty()
                && session.getDocuments().stream().allMatch(d -> "FAILED".equals(d.getStatus()));

        for (ExtractedField field : session.getFields().values()) {
            if (field.employeeApproved()) continue;
            String code = field.getFieldCode();
            if (!field.isEnabled() || registryService.isDisabled(code)) {
                field.setValue(null);
                field.setSourceDocument(null);
                field.setStatus("DISABLED");
                field.setValidationStatus("NOT_APPLICABLE");
                field.setEmployeeVerificationStatus("NOT_APPLICABLE");
                continue;
            }
            if (registryService.isDeferredSummary(code)) {
                field.setValue(null);
                field.setSourceDocument(null);
                field.setStatus("DEFERRED_SUMMARY");
                field.setValidationStatus("NOT_APPLICABLE");
                field.setEmployeeVerificationStatus("NOT_APPLICABLE");
                continue;
            }

            List<FieldCandidate> cands = field.getCandidates();
            if (cands.isEmpty()) {
                field.setValue(null);
                field.setSourceDocument(null);
                field.setStatus(allDocsFailed ? "EXTRACTION_FAILED" : "MISSING");
                field.setValidationStatus(allDocsFailed ? "INVALID" : "MISSING");
                field.setValidationReason(allDocsFailed
                        ? "TEXT_EXTRACTION_FAILED: All uploaded documents failed OCR"
                        : diagnoseMissingReason(session, code));
                field.setEmployeeVerificationStatus("PENDING_REVIEW");
                continue;
            }

            cands.sort(Comparator
                    .comparingInt((FieldCandidate c) -> validationRank(c.getValidationStatus()))
                    .thenComparing(Comparator.comparingInt(FieldCandidate::getSourcePriority).reversed())
                    .thenComparing(c -> c.getConfidenceScore() != null ? -c.getConfidenceScore() : 0.0));

            List<String> equivalenceReps = new ArrayList<>();
            for (FieldCandidate cand : cands) {
                String nv = cand.getNormalizedValue() == null ? "" : cand.getNormalizedValue().trim();
                if (nv.isEmpty()) continue;
                boolean matchedGroup = equivalenceReps.stream()
                        .anyMatch(rep -> crossDocService.valuesFormattingEquivalent(code, rep, nv));
                if (!matchedGroup) {
                    equivalenceReps.add(nv);
                }
            }

            String sourceDocs = cands.stream()
                    .map(c -> c.getEvidence() != null ? c.getEvidence().documentName() : null)
                    .filter(n -> n != null && !n.isBlank())
                    .distinct()
                    .collect(Collectors.joining(", "));
            field.setSourceDocument(sourceDocs.isEmpty() ? null : sourceDocs);

            if (equivalenceReps.size() > 1) {
                String conflictReason = "Conflicting values across documents: " + String.join(" vs ", equivalenceReps);
                field.setValue(null);
                field.setStatus("CONFLICT_PENDING");
                field.setValidationStatus("NEEDS_REVIEW");
                field.setValidationReason(conflictReason);
                field.setConfidenceScore(cands.get(0).getConfidenceScore());
                field.setMatchedEntity(cands.get(0).getMatchedEntity());
                field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                session.getConflicts().add(new FieldConflict(
                        field.getFieldCode(),
                        field.getDescription(),
                        List.copyOf(cands),
                        null,
                        false,
                        conflictReason,
                        "CONFIRMATION_REQUIRED"
                ));
                continue;
            }

            FieldCandidate primary = cands.get(0);
            List<String> warnings = new ArrayList<>(primary.getWarnings());
            field.setMatchedEntity(primary.getMatchedEntity());
            field.setValidationReason(primary.getValidationReason());
            if ("INVALID".equals(primary.getValidationStatus())) {
                // Section 18: Never display rejected candidate confidence or source as accepted final-field values
                field.setValue(null);
                field.setSourceDocument(null);
                field.setConfidenceScore(null);
                // Keep an invalid candidate visible as an ambiguity requiring
                // review. The value/source/confidence remain cleared so a
                // rejected value can never look accepted, while the review UI
                // still explains why the field needs attention.
                field.setStatus("AMBIGUOUS");
                field.setValidationStatus("INVALID");
                field.setWarnings(warnings);
                field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            } else if ("REVIEW_REQUIRED".equals(primary.getValidationStatus())) {
                boolean reportedStatus = "PCIBIL'".equals(code) && primary.getNormalizedValue() != null
                        && !primary.getNormalizedValue().matches("[0-9]+");
                field.setValue(reportedStatus ? primary.getNormalizedValue() : null);
                field.setConfidenceScore(reportedStatus ? primary.getConfidenceScore() : null);
                field.setStatus("AMBIGUOUS");
                field.setValidationStatus("NEEDS_REVIEW");
                field.setWarnings(warnings);
                field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            } else {
                field.setConfidenceScore(primary.getConfidenceScore());
                if ("USER_CONFIGURED_DEFAULT".equals(primary.getEvidence() != null ? primary.getEvidence().extractionMethod() : "")) {
                    field.setValue(primary.getNormalizedValue());
                    field.setStatus("DEFAULT");
                    field.setValidationStatus("NEEDS_REVIEW");
                    field.setWarnings(warnings);
                    field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                } else if (registryService.isCalculated(code)) {
                    field.setValue(primary.getNormalizedValue());
                    field.setStatus("CALCULATED");
                    field.setValidationStatus("VALIDATED");
                    field.setWarnings(warnings);
                    field.setEmployeeVerificationStatus("PENDING_REVIEW");
                } else {
                    field.setValue(primary.getNormalizedValue());
                    field.setStatus("EXTRACTED");
                    field.setValidationStatus("VALIDATED");
                    field.setWarnings(warnings);
                    field.setEmployeeVerificationStatus("PENDING_REVIEW");
                }
            }
        }

        crossDocService.verifyPanGstinConsistency(session);

        // Rule 6: Synchronize FFADD' strictly from finalized FRADD' when configured
        syncFactoryFromRegisteredAddress(session);
        long elapsedMs = (System.nanoTime() - mergeStartNs) / 1_000_000L;
        Long prevMs = session.getValidationDurationMs();
        session.setValidationDurationMs(prevMs == null ? elapsedMs : prevMs + elapsedMs);
    }

    private String diagnoseMissingReason(ProcessingSession session, String fieldCode) {
        if (session == null || fieldCode == null) return "LABEL_NOT_FOUND: No verified candidate extracted";
        List<String> docTypes = session.getDocuments().stream()
                .map(d -> d.getDocumentType() == null ? "" : d.getDocumentType())
                .toList();
        boolean hasIdentityReject = session.getErrors().stream()
                .anyMatch(e -> e != null && e.contains("Rejected personal credit report"));

        if ("PROPFANAME'".equals(fieldCode)) {
            boolean hasPan = docTypes.stream().anyMatch(t -> t.equals("PAN_CARD") || t.equals("COMBINED_PAN_AADHAAR"));
            return hasPan
                    ? "LABEL_NOT_FOUND: PAN card found but Father's Name could not be verified"
                    : "DOCUMENT_NOT_FOUND: No readable proprietor PAN card detected in session";
        }
        if ("PCIBIL'".equals(fieldCode) || "PCIBILDATE'".equals(fieldCode)) {
            boolean hasCibil = docTypes.contains("PERSONAL_CIBIL");
            if (!hasCibil) return "DOCUMENT_NOT_FOUND: No personal CIBIL report uploaded";
            if (hasIdentityReject) return "IDENTITY_MISMATCH: Personal CIBIL report rejected by proprietor identity check";
            return "PCIBIL'".equals(fieldCode)
                    ? "SCORE_NOT_FOUND: Personal CIBIL report parsed but score region could not be verified"
                    : "DATE_PARSE_FAILED: Personal CIBIL report parsed but Report Date & Time not found";
        }
        if ("PCRIF'".equals(fieldCode) || "PCRIFDATE'".equals(fieldCode)) {
            boolean hasCrif = docTypes.contains("PERSONAL_CRIF");
            if (!hasCrif) return "DOCUMENT_NOT_FOUND: No personal CRIF report uploaded";
            if (hasIdentityReject) return "IDENTITY_MISMATCH: Personal CRIF report rejected by proprietor identity check";
            return "PCRIF'".equals(fieldCode)
                    ? "SCORE_NOT_FOUND: Personal CRIF report parsed but score not found"
                    : "DATE_PARSE_FAILED: Personal CRIF report parsed but Date of Request not found";
        }
        if ("FCRIF'".equals(fieldCode) || "FCRIFDATE'".equals(fieldCode)) {
            if (!docTypes.contains("COMMERCIAL_CRIF")) return "DOCUMENT_NOT_FOUND: No commercial CRIF report uploaded";
            return "FCRIF'".equals(fieldCode)
                    ? "SCORE_NOT_FOUND: Commercial CRIF report parsed but score not found"
                    : "DATE_PARSE_FAILED: Commercial CRIF report parsed but Date of Issue not found";
        }
        if ("FEMAILID'".equals(fieldCode)) {
            return "LABEL_NOT_FOUND: No verified borrower email found in Udyam, Commercial CIBIL, or Commercial CRIF";
        }
        return "LABEL_NOT_FOUND: No verified candidate extracted from uploaded documents";
    }

    private int validationRank(String status) {
        if ("VALID".equals(status)) return 0;
        if ("REVIEW_REQUIRED".equals(status)) return 1;
        return 2;
    }

    public static void syncFactoryFromRegisteredAddress(ProcessingSession session) {
        syncFactoryFromRegisteredAddress(session, List.of());
    }

    public static void syncFactoryFromRegisteredAddress(ProcessingSession session, List<String> separateFactoryWarnings) {
        ExtractedField fradd = session.getFields().get("FRADD'");
        ExtractedField ffadd = session.getFields().get("FFADD'");
        if (fradd == null || ffadd == null || !ffadd.isEnabled()) return;

        ffadd.getCandidates().clear();
        ffadd.getWarnings().clear();
        if (separateFactoryWarnings != null && !separateFactoryWarnings.isEmpty()) {
            ffadd.getWarnings().addAll(separateFactoryWarnings);
        }
        String frVal = fradd.getValue();
        String frStatus = fradd.getStatus();
        // Permanent guard: NEVER allow a date-only string into FFADD'
        boolean frIsDate = frVal != null && new FieldNormalizationService().parseUnambiguousDate(frVal.trim()) != null;
        if (frVal != null && !frVal.isBlank() && !frIsDate) {
            SourceEvidence baseEv = !fradd.getCandidates().isEmpty() ? fradd.getCandidates().get(0).getEvidence() : null;
            SourceEvidence derivedEv = new SourceEvidence(
                    baseEv != null ? baseEv.documentId() : "derived-fradd",
                    baseEv != null ? baseEv.documentName() : fradd.getSourceDocument(),
                    baseEv != null ? baseEv.pageNumber() : null,
                    "Derived identically from finalized FRADD': " + frVal,
                    "DERIVED_FROM_FRADD",
                    baseEv != null ? baseEv.ocrConfidence() : null,
                    baseEv != null ? baseEv.boundingBox() : null,
                    baseEv != null ? baseEv.documentType() : null,
                    "Derived from FRADD'",
                    null,
                    "MATCHED",
                    null,
                    null,
                    baseEv != null ? baseEv.templateId() : null,
                    baseEv != null ? baseEv.cardType() : null,
                    baseEv != null ? baseEv.ocrEngine() : null
            );
            FieldCandidate derivedCand = new FieldCandidate(
                    UUID.randomUUID().toString(),
                    "FFADD'",
                    "FIRM_FACTORY_ADDRESS",
                    "FIRM",
                    frVal,
                    frVal,
                    derivedEv,
                    "VALID",
                    List.of("Populated identically from FRADD' per FFADD' = FRADD' business rule")
            );
            derivedCand.setSourcePriority(100);
            derivedCand.setConfidenceScore(fradd.getConfidenceScore() != null ? fradd.getConfidenceScore() : 0.90);
            derivedCand.setMatchedEntity(fradd.getMatchedEntity());
            derivedCand.setValidationReason("Derived identically from FRADD'");
            ffadd.getCandidates().add(derivedCand);
            ffadd.setValue(frVal);
            ffadd.setSourceDocument(fradd.getSourceDocument());
            ffadd.setConfidenceScore(fradd.getConfidenceScore());
            ffadd.setMatchedEntity(fradd.getMatchedEntity());
            ffadd.setValidationReason(separateFactoryWarnings != null && !separateFactoryWarnings.isEmpty()
                    ? String.join("; ", separateFactoryWarnings)
                    : "Synchronized from FRADD' per FFADD' = FRADD' rule");
            boolean hasDiffWarn = separateFactoryWarnings != null && !separateFactoryWarnings.isEmpty();
            ffadd.setStatus("DERIVED");
            ffadd.setValidationStatus(hasDiffWarn ? "NEEDS_REVIEW" : ("APPROVED".equals(frStatus) ? "CONFIRMED" : "VALIDATED"));
            ffadd.setEmployeeVerificationStatus(hasDiffWarn ? "CONFIRMATION_REQUIRED" : ("APPROVED".equals(frStatus) ? "APPROVED" : "PENDING_REVIEW"));
        } else {
            ffadd.setValue(null);
            ffadd.setSourceDocument(null);
            ffadd.setConfidenceScore(null);
            ffadd.setStatus("MISSING");
            ffadd.setValidationStatus("MISSING");
            ffadd.setValidationReason("Awaiting finalized FRADD'");
            ffadd.setEmployeeVerificationStatus("PENDING_REVIEW");
        }
    }
}
