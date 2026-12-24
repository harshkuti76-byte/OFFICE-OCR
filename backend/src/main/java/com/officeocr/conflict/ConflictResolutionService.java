package com.officeocr.conflict;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.entity.EmployeeCorrection;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.FieldConflict;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.ProcessingState;
import com.officeocr.extraction.AddressNormalizationService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.FirmIdentityService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.extraction.ProprietorIdentityService.MatchStatus;
import com.officeocr.extraction.ProprietorIdentityService.ProprietorIdentity;
import com.officeocr.service.CorrectionStoreService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.summary.SummaryGenerationService;
import com.officeocr.validation.CrossDocumentVerificationService;
import com.officeocr.validation.FieldValidationService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ConflictResolutionService {

    private final FieldRegistryService registryService;
    private final FieldValidationService validationService;
    private final CorrectionStoreService correctionStoreService;
    private final CrossDocumentVerificationService crossDocService;
    private final ProprietorIdentityService propIdentityService;
    private SummaryGenerationService summaryGenerationService;

    @Autowired
    public ConflictResolutionService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            CorrectionStoreService correctionStoreService,
            CrossDocumentVerificationService crossDocService,
            ProprietorIdentityService propIdentityService,
            SummaryGenerationService summaryGenerationService
    ) {
        this.registryService = registryService;
        this.validationService = validationService;
        this.correctionStoreService = correctionStoreService;
        this.crossDocService = crossDocService;
        this.propIdentityService = propIdentityService;
        this.summaryGenerationService = summaryGenerationService;
    }

    public ConflictResolutionService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            CorrectionStoreService correctionStoreService,
            CrossDocumentVerificationService crossDocService,
            ProprietorIdentityService propIdentityService
    ) {
        this(registryService, validationService, correctionStoreService, crossDocService, propIdentityService, null);
    }

    public ConflictResolutionService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            CorrectionStoreService correctionStoreService,
            CrossDocumentVerificationService crossDocService
    ) {
        this(
                registryService,
                validationService,
                correctionStoreService,
                crossDocService,
                new ProprietorIdentityService(new FieldNormalizationService())
        );
    }

    public ConflictResolutionService(FieldRegistryService registryService, FieldValidationService validationService) {
        this(
                registryService,
                validationService,
                new CorrectionStoreService(),
                new CrossDocumentVerificationService(new FirmIdentityService(new FieldNormalizationService()), validationService),
                new ProprietorIdentityService(new FieldNormalizationService())
        );
    }

    public void resolveConflicts(ProcessingSession session, Map<String, String> resolutions) {
        if (resolutions == null) return;
        for (Map.Entry<String, String> entry : resolutions.entrySet()) {
            String code = entry.getKey();
            String rawNext = entry.getValue() == null || entry.getValue().isBlank() ? null : entry.getValue().trim();
            if (rawNext == null) {
                applyFieldAction(session, code, "REJECT", null, null, "Cleared via conflict resolution");
            } else {
                applyFieldAction(session, code, "MANUAL_CORRECT", null, rawNext, "Resolved via conflict resolution");
            }
        }
    }

    public ExtractedField applyFieldAction(
            ProcessingSession session,
            String inputCode,
            String action,
            String candidateId,
            String manualValue,
            String reason
    ) {
        String fieldCode = FieldRegistryService.canonicalKey(inputCode) + "'";
        if ("FFADD'".equals(fieldCode)) {
            throw new IllegalArgumentException("Edit registered address FRADD' to change the derived factory address.");
        }
        if (registryService.isDisabled(fieldCode)) {
            throw new IllegalArgumentException("Cannot modify disabled field: " + fieldCode);
        }
        if (registryService.isSummaryField(fieldCode) && summaryGenerationService != null) {
            return summaryGenerationService.applySummaryAction(session, fieldCode, action, manualValue, reason);
        }
        ExtractedField field = session.getFields().get(fieldCode);
        if (field == null) {
            throw new IllegalArgumentException("Unknown field code: " + fieldCode);
        }

        String normalizedAction = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        String prev = field.getValue();
        String note = (reason == null || reason.isBlank()) ? null : reason.trim();

        switch (normalizedAction) {
            case "CONFIRM", "APPROVE" -> {
                String current = field.getValue();
                if (current == null || current.isBlank()) {
                    throw new IllegalArgumentException("Cannot confirm empty field " + fieldCode + "; provide a manual value or select a candidate.");
                }
                var outcome = validationService.validate(fieldCode, current);
                if ("INVALID".equals(outcome.status())) {
                    throw new IllegalArgumentException("Validation failed for " + fieldCode + ": " + String.join("; ", outcome.warnings()));
                }
                field.setValue(outcome.normalizedValue());
                field.setStatus("APPROVED");
                field.setValidationStatus("CONFIRMED");
                field.setEmployeeVerificationStatus("APPROVED");
                field.setValidationReason(note != null ? note : "Confirmed by employee");
            }
            case "SELECT_CANDIDATE" -> {
                if (candidateId == null || candidateId.isBlank()) {
                    throw new IllegalArgumentException("candidateId is required for SELECT_CANDIDATE");
                }
                FieldCandidate chosen = field.getCandidates().stream()
                        .filter(c -> candidateId.equals(c.getCandidateId()))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Candidate not found: " + candidateId));
                var outcome = validationService.validate(fieldCode, chosen.getNormalizedValue());
                if ("INVALID".equals(outcome.status())) {
                    throw new IllegalArgumentException("Selected candidate fails validation for " + fieldCode + ": " + String.join("; ", outcome.warnings()));
                }
                field.getCandidates().remove(chosen);
                field.getCandidates().add(0, chosen);
                field.setValue(outcome.normalizedValue());
                field.setWarnings(outcome.warnings());
                field.setConfidenceScore(chosen.getConfidenceScore());
                field.setMatchedEntity(chosen.getMatchedEntity());
                if (chosen.getEvidence() != null && chosen.getEvidence().documentName() != null) {
                    field.setSourceDocument(chosen.getEvidence().documentName());
                }
                field.setStatus("APPROVED");
                field.setValidationStatus("CONFIRMED");
                field.setEmployeeVerificationStatus("APPROVED");
                field.setValidationReason(note != null ? note : "Employee selected candidate " + candidateId);
            }
            case "MANUAL_CORRECT", "CORRECT" -> {
                String rawNext = manualValue == null ? "" : manualValue.trim();
                if (rawNext.isEmpty()) {
                    throw new IllegalArgumentException("manualValue cannot be empty for MANUAL_CORRECT");
                }
                var outcome = validationService.validate(fieldCode, rawNext);
                if ("INVALID".equals(outcome.status())) {
                    throw new IllegalArgumentException("Validation failed for " + fieldCode + ": " + String.join("; ", outcome.warnings()));
                }
                field.setValue(outcome.normalizedValue());
                field.setWarnings(outcome.warnings());
                field.setStatus("APPROVED");
                field.setValidationStatus("CONFIRMED");
                field.setEmployeeVerificationStatus("APPROVED");
                field.setValidationReason(note != null ? "Manual correction: " + note : "Manual correction confirmed by employee");
            }
            case "REJECT", "CLEAR" -> {
                field.setValue(null);
                field.setStatus("MISSING");
                field.setValidationStatus("MISSING");
                field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                field.setValidationReason(note != null ? "Rejected by employee: " + note : "Value rejected by employee");
            }
            default -> throw new IllegalArgumentException("Unsupported field action: " + action);
        }

        // Resolve conflict entry if field now has an approved value
        if ("APPROVED".equals(field.getStatus())) {
            session.getConflicts().removeIf(c -> fieldCode.equals(c.fieldCode()));
        } else if ("REJECT".equals(normalizedAction) || "CLEAR".equals(normalizedAction)) {
            session.getConflicts().removeIf(c -> fieldCode.equals(c.fieldCode()));
        }

        String docType = !field.getCandidates().isEmpty() && field.getCandidates().get(0).getEvidence() != null
                ? field.getCandidates().get(0).getEvidence().documentType()
                : null;
        String srcEv = !field.getCandidates().isEmpty() && field.getCandidates().get(0).getEvidence() != null
                ? field.getCandidates().get(0).getEvidence().supportingText()
                : field.getSourceDocument();
        EmployeeCorrection correction = new EmployeeCorrection(
                fieldCode,
                prev,
                field.getValue(),
                Instant.now().toString(),
                "APPROVED".equals(field.getStatus()),
                docType,
                srcEv,
                note != null ? note : normalizedAction,
                "phase5-v1"
        );
        session.getCorrections().add(correction);
        correctionStoreService.recordCorrection(session, correction);

        applyDependentRecalculations(session, fieldCode, prev, field.getValue());
        updateSessionReviewState(session);
        return field;
    }

    private void applyDependentRecalculations(ProcessingSession session, String fieldCode, String prev, String next) {
        boolean valueChanged = !Objects.equals(prev, next);

        // Rule 6: Synchronize FFADD' automatically whenever FRADD' is updated
        if ("FRADD'".equals(fieldCode)) {
            CandidateMergeService.syncFactoryFromRegisteredAddress(session);
        }

        // Recalculate PROPAGE' whenever PROPDOB' changes
        if ("PROPDOB'".equals(fieldCode)) {
            ExtractedField ageField = session.getFields().get("PROPAGE'");
            if (ageField != null && ageField.isEnabled()) {
                if (next == null) {
                    session.setAgeMonths(null);
                    session.setAgeDays(null);
                    ageField.setValue(null);
                    ageField.setStatus("MISSING");
                    ageField.setValidationStatus("MISSING");
                    ageField.setEmployeeVerificationStatus("PENDING_REVIEW");
                    ageField.setValidationReason("Cleared because PROPDOB' was cleared");
                } else {
                    LocalDate refDate = session.getAgeReferenceDate() != null
                            ? session.getAgeReferenceDate()
                            : LocalDate.now(FieldValidationService.INDIA_ZONE);
                    var detailed = validationService.calculateDetailedAge(next, refDate);
                    if (detailed != null) {
                        boolean wasApprovedBefore = "APPROVED".equals(ageField.getEmployeeVerificationStatus());
                        session.setAgeMonths(detailed.months());
                        session.setAgeDays(detailed.days());
                        ageField.setValue(String.valueOf(detailed.years()));
                        ageField.setStatus("CALCULATED");
                        ageField.setValidationStatus(valueChanged && prev != null && wasApprovedBefore ? "NEEDS_REVIEW" : "VALIDATED");
                        ageField.setEmployeeVerificationStatus(valueChanged && prev != null && wasApprovedBefore ? "CONFIRMATION_REQUIRED" : "APPROVED");
                        ageField.setValidationReason("Recalculated via Period.between(PROPDOB', Asia/Kolkata)");
                    }
                }
            }
        }

        // Re-check cross-document PAN vs GSTIN consistency when FGST', FPAN', or PROPPAN' changes
        if ("FGST'".equals(fieldCode) || "FPAN'".equals(fieldCode) || "PROPPAN'".equals(fieldCode)) {
            crossDocService.verifyPanGstinConsistency(session);
        }

        // Revalidate personal credit identities & reset stale confirmations whenever PROPNAME' changes
        if ("PROPNAME'".equals(fieldCode) && valueChanged) {
            session.setProprietorNameResolved(next);
            ExtractedField panF = session.getFields().get("PROPPAN'");
            ExtractedField dobF = session.getFields().get("PROPDOB'");
            LocalDate dobParsed = dobF != null && dobF.getValue() != null ? validationService.parseDate(dobF.getValue()) : null;
            ProprietorIdentity updatedIdentity = new ProprietorIdentity(
                    next,
                    session.getProprietorFatherNameResolved(),
                    panF != null ? panF.getValue() : session.getProprietorPanResolved(),
                    dobParsed,
                    null,
                    null,
                    session.isFirmIdentityVerified(),
                    List.of()
            );

            for (String creditCode : List.of("PCIBIL'", "PCIBILDATE'", "PCRIF'", "PCRIFDATE'")) {
                ExtractedField cf = session.getFields().get(creditCode);
                if (cf == null || !cf.isEnabled()) continue;
                boolean hadData = (cf.getValue() != null && !cf.getValue().isBlank()) || !cf.getCandidates().isEmpty();
                if (!hadData) continue;

                boolean mismatched = false;
                String mismatchReason = null;
                if (session.getLastOcrResult() != null && session.getLastOcrResult().documents() != null && next != null) {
                    String expectedDocType = creditCode.startsWith("PCIBIL") ? "PERSONAL_CIBIL" : "PERSONAL_CRIF";
                    String srcName = cf.getSourceDocument();
                    for (InternalDocumentResultDto doc : session.getLastOcrResult().documents()) {
                        if (!expectedDocType.equals(doc.documentType())) continue;
                        if (srcName != null && doc.filename() != null && !srcName.contains(doc.filename())) continue;
                        CreditReportFactsDto facts = doc.creditReportFacts() != null && !doc.creditReportFacts().isEmpty()
                                ? doc.creditReportFacts().get(0) : null;
                        var match = propIdentityService.verifyPersonalCreditReport(updatedIdentity, doc, facts);
                        if (match.status() == MatchStatus.MISMATCH) {
                            mismatched = true;
                            mismatchReason = match.reason();
                            break;
                        }
                    }
                }

                if (mismatched) {
                    cf.setValue(null);
                    cf.setStatus("AMBIGUOUS");
                    cf.setValidationStatus("NEEDS_REVIEW");
                    cf.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                    String msg = "Personal credit identity mismatch after PROPNAME' update: " + mismatchReason;
                    cf.setValidationReason(msg);
                    if (!cf.getWarnings().contains(msg)) cf.getWarnings().add(msg);
                } else {
                    if ("APPROVED".equals(cf.getStatus())) {
                        cf.setStatus("EXTRACTED");
                    }
                    cf.setValidationStatus("NEEDS_REVIEW");
                    cf.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                    String msg = "Upstream PROPNAME' changed; personal credit report identity requires re-verification";
                    cf.setValidationReason(msg);
                    if (!cf.getWarnings().contains(msg)) cf.getWarnings().add(msg);
                }
            }
        }

        if (summaryGenerationService != null) {
            summaryGenerationService.onUpstreamFieldChanged(session, fieldCode);
        }
    }

    private void updateSessionReviewState(ProcessingSession session) {
        boolean hasUnresolvedIssues = !session.getConflicts().isEmpty()
                || session.getFields().values().stream().anyMatch(f ->
                        f.isEnabled() && (
                                "CONFLICT_PENDING".equals(f.getStatus())
                                || "AMBIGUOUS".equals(f.getStatus())
                                || "INVALID".equals(f.getValidationStatus())
                        ));
        session.setStatus(hasUnresolvedIssues ? ProcessingState.REVIEW_REQUIRED : ProcessingState.READY_FOR_EXPORT);
    }
}
