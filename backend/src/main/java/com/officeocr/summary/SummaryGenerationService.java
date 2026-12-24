package com.officeocr.summary;

import com.officeocr.entity.EmployeeCorrection;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.ProcessingState;
import com.officeocr.entity.SummaryEvidence;
import com.officeocr.service.CorrectionStoreService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.summary.CreditSummaryGenerationHelper.Outcome;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Service;

/**
 * Centralized Phase 6 summary generation, dependency regeneration, validation,
 * and employee review orchestrator.
 * Generates the six summary fields: FCBRIEF', FCRIFBRIEF', FBACKGROUND',
 * PROPBACKGROUND', PCIBILBRIEF', PCRIFBRIEF'.
 */
@Service
public class SummaryGenerationService {

    public static final List<String> SUMMARY_CODES = List.of(
            "FCBRIEF'", "FCRIFBRIEF'", "FBACKGROUND'", "PROPBACKGROUND'", "PCIBILBRIEF'", "PCRIFBRIEF'");

    private final FieldRegistryService registryService;
    private final CommercialCibilSummaryGenerator commercialCibilGenerator;
    private final CommercialCrifSummaryGenerator commercialCrifGenerator;
    private final FirmBackgroundGenerator firmBackgroundGenerator;
    private final ProprietorBackgroundGenerator proprietorBackgroundGenerator;
    private final PersonalCibilSummaryGenerator personalCibilGenerator;
    private final PersonalCrifSummaryGenerator personalCrifGenerator;
    private final SummaryDependencyResolver dependencyResolver;
    private final SummaryEvidenceValidator validator;
    private final CorrectionStoreService correctionStoreService;

    public SummaryGenerationService(
            FieldRegistryService registryService,
            CommercialCibilSummaryGenerator commercialCibilGenerator,
            CommercialCrifSummaryGenerator commercialCrifGenerator,
            FirmBackgroundGenerator firmBackgroundGenerator,
            ProprietorBackgroundGenerator proprietorBackgroundGenerator,
            PersonalCibilSummaryGenerator personalCibilGenerator,
            PersonalCrifSummaryGenerator personalCrifGenerator,
            SummaryDependencyResolver dependencyResolver,
            SummaryEvidenceValidator validator,
            CorrectionStoreService correctionStoreService) {
        this.registryService = registryService;
        this.commercialCibilGenerator = commercialCibilGenerator;
        this.commercialCrifGenerator = commercialCrifGenerator;
        this.firmBackgroundGenerator = firmBackgroundGenerator;
        this.proprietorBackgroundGenerator = proprietorBackgroundGenerator;
        this.personalCibilGenerator = personalCibilGenerator;
        this.personalCrifGenerator = personalCrifGenerator;
        this.dependencyResolver = dependencyResolver;
        this.validator = validator;
        this.correctionStoreService = correctionStoreService;
    }

    public void generateAllSummaries(ProcessingSession session) {
        generateAllSummaries(session, false);
    }

    public void generateAllSummaries(ProcessingSession session, boolean forceOverwrite) {
        if (session == null)
            return;
        long startedNs = System.nanoTime();
        for (String code : SUMMARY_CODES) {
            generateSingleSummary(session, code, forceOverwrite);
        }
        session.setSummaryGenerationDurationMs((System.nanoTime() - startedNs) / 1_000_000L);
    }

    public ExtractedField generateSingleSummary(ProcessingSession session, String fieldCode, boolean forceOverwrite) {
        if (!registryService.isSummaryField(fieldCode)) {
            throw new IllegalArgumentException("Not a Phase 6 summary field: " + fieldCode);
        }
        ExtractedField field = session.getFields().get(fieldCode);
        if (field == null || !field.isEnabled()) {
            throw new IllegalArgumentException("Summary field unavailable: " + fieldCode);
        }

        SummaryEvidence existingEv = session.getSummaryMetadata().get(fieldCode);
        if (!forceOverwrite && existingEv != null
                && (existingEv.isManuallyEdited() || "CONFIRMED".equals(field.getStatus())
                        || "APPROVED".equals(field.getStatus()))) {
            return field;
        }

        Outcome outcome = switch (fieldCode) {
            case "FCBRIEF'" -> commercialCibilGenerator.generate(session);
            case "FCRIFBRIEF'" -> commercialCrifGenerator.generate(session);
            case "FBACKGROUND'" -> firmBackgroundGenerator.generate(session);
            case "PROPBACKGROUND'" -> proprietorBackgroundGenerator.generate(session);
            case "PCIBILBRIEF'" -> personalCibilGenerator.generate(session);
            case "PCRIFBRIEF'" -> personalCrifGenerator.generate(session);
            default -> throw new IllegalArgumentException("Unsupported summary field: " + fieldCode);
        };

        SummaryEvidence ev = outcome.evidence();
        field.setValue(outcome.text());
        field.setStatus(outcome.status());
        field.setValidationStatus(outcome.validationStatus());
        field.setEmployeeVerificationStatus(outcome.verificationStatus());
        field.setConfidenceScore(ev.getConfidenceScore());
        field.setWarnings(outcome.warnings());
        field.setSourceDocument(ev.getSourceDocuments() != null && !ev.getSourceDocuments().isEmpty()
                ? String.join(", ", ev.getSourceDocuments())
                : null);
        field.setValidationReason(!outcome.warnings().isEmpty()
                ? String.join("; ", outcome.warnings())
                : ("GENERATED".equals(outcome.status()) || "GENERATED_SUMMARY".equals(outcome.status())
                        ? "Generated from verified documents (" + SummaryTemplateRegistry.TEMPLATE_VERSION + ")"
                        : "Missing required source facts"));
        session.getSummaryMetadata().put(fieldCode, ev);
        return field;
    }

    public void onUpstreamFieldChanged(ProcessingSession session, String changedFieldCode) {
        if (session == null || changedFieldCode == null)
            return;
        List<String> affected = dependencyResolver.affectedSummariesFor(changedFieldCode);
        if (affected.isEmpty())
            return;

        long startedNs = System.nanoTime();
        for (String sumCode : affected) {
            ExtractedField sf = session.getFields().get(sumCode);
            if (sf == null || !sf.isEnabled())
                continue;
            SummaryEvidence se = session.getSummaryMetadata().get(sumCode);
            boolean hasExistingValue = sf.getValue() != null && !sf.getValue().isBlank();
            boolean protectedByEmployee = (se != null && se.isManuallyEdited())
                    || "CONFIRMED".equals(sf.getStatus())
                    || "APPROVED".equals(sf.getStatus());
            if (protectedByEmployee || hasExistingValue) {
                if (se != null) {
                    se.setOutdated(true);
                    se.setValidationStatus("NEEDS_REVIEW");
                    String warn = "Upstream field " + changedFieldCode
                            + " changed; summary is stale and should be regenerated.";
                    if (!se.getWarnings().contains(warn)) {
                        se.getWarnings().add(warn);
                    }
                }
                sf.setStatus("STALE");
                sf.setValidationStatus("NEEDS_REVIEW");
                sf.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                String msg = "Upstream field " + changedFieldCode
                        + " changed; summary is STALE (regenerate to refresh).";
                if (!sf.getWarnings().contains(msg))
                    sf.getWarnings().add(msg);
                sf.setValidationReason(msg);
            } else {
                generateSingleSummary(session, sumCode, true);
            }
        }
        session.setSummaryGenerationDurationMs(
                session.getSummaryGenerationDurationMs() + ((System.nanoTime() - startedNs) / 1_000_000L));
    }

    public ExtractedField applySummaryAction(
            ProcessingSession session,
            String fieldCode,
            String action,
            String editedText,
            String reason) {
        if (!registryService.isSummaryField(fieldCode)) {
            throw new IllegalArgumentException("Not a Phase 6 summary field: " + fieldCode);
        }
        ExtractedField field = session.getFields().get(fieldCode);
        if (field == null || !field.isEnabled()) {
            throw new IllegalArgumentException("Summary field unavailable: " + fieldCode);
        }

        String normAction = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        String prev = field.getValue();
        String note = (reason == null || reason.isBlank()) ? null : reason.trim();

        switch (normAction) {
            case "REGENERATE" -> {
                generateSingleSummary(session, fieldCode, true);
                SummaryEvidence regenEv = session.getSummaryMetadata().get(fieldCode);
                if (regenEv != null) {
                    regenEv.setManuallyEdited(false);
                    regenEv.setOutdated(false);
                    regenEv.setDataOrigin("OCR_EXTRACTED");
                }
            }
            case "EDIT", "MANUAL_CORRECT" -> {
                String clean = editedText == null ? "" : editedText.trim();
                List<String> errs = validator.validateGeneratedText(fieldCode, clean);
                if (!errs.isEmpty()) {
                    throw new IllegalArgumentException("Summary validation failed: " + String.join("; ", errs));
                }
                SummaryEvidence se = session.getSummaryMetadata().computeIfAbsent(fieldCode, k -> {
                    SummaryEvidence created = new SummaryEvidence();
                    created.setFieldCode(fieldCode);
                    return created;
                });
                se.setGeneratedText(clean);
                se.setManuallyEdited(true);
                se.setOutdated(false);
                se.setDataOrigin("EMPLOYEE_ENTERED");
                se.setValidationStatus("NEEDS_REVIEW");
                se.setGeneratedAt(Instant.now().toString());
                field.setValue(clean);
                field.setStatus("REVIEW_REQUIRED");
                field.setValidationStatus("NEEDS_REVIEW");
                field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                field.setValidationReason(note != null ? "Edited manually (" + note + "); confirmation required"
                        : "Manually edited summary; employee confirmation required");
            }
            case "CONFIRM", "APPROVE" -> {
                String current = field.getValue();
                List<String> errs = validator.validateGeneratedText(fieldCode, current);
                if (!errs.isEmpty()) {
                    throw new IllegalArgumentException("Cannot confirm summary: " + String.join("; ", errs));
                }
                SummaryEvidence se = session.getSummaryMetadata().computeIfAbsent(fieldCode, k -> {
                    SummaryEvidence created = new SummaryEvidence();
                    created.setFieldCode(fieldCode);
                    return created;
                });
                se.setOutdated(false);
                se.setValidationStatus("CONFIRMED");
                field.setStatus("CONFIRMED");
                field.setValidationStatus("CONFIRMED");
                field.setEmployeeVerificationStatus("APPROVED");
                field.setValidationReason(note != null ? note : "Summary confirmed by employee");
            }
            default -> throw new IllegalArgumentException("Unsupported summary action: " + action);
        }

        if (!Objects.equals(prev, field.getValue()) || "CONFIRM".equals(normAction) || "APPROVE".equals(normAction)
                || "REGENERATE".equals(normAction)) {
            SummaryEvidence se = session.getSummaryMetadata().get(fieldCode);
            String srcDocs = se != null && se.getSourceDocuments() != null ? String.join(", ", se.getSourceDocuments())
                    : field.getSourceDocument();
            EmployeeCorrection corr = new EmployeeCorrection(
                    fieldCode,
                    prev,
                    field.getValue(),
                    Instant.now().toString(),
                    "CONFIRMED".equals(field.getStatus()) || "APPROVED".equals(field.getStatus()),
                    "SUMMARY",
                    srcDocs,
                    note != null ? note : normAction,
                    SummaryTemplateRegistry.TEMPLATE_VERSION);
            session.getCorrections().add(corr);
            correctionStoreService.recordCorrection(session, corr);
        }

        boolean hasBlocking = !session.getConflicts().isEmpty()
                || session.getFields().values().stream()
                        .anyMatch(f -> f.isEnabled() && ("CONFLICT_PENDING".equals(f.getStatus())
                                || "AMBIGUOUS".equals(f.getStatus())
                                || "INVALID".equals(f.getValidationStatus())));
        session.setStatus(hasBlocking ? ProcessingState.REVIEW_REQUIRED : ProcessingState.READY_FOR_EXPORT);
        return field;
    }

    public SummaryEvidence getSummaryEvidence(ProcessingSession session, String fieldCode) {
        if (!registryService.isSummaryField(fieldCode)) {
            throw new IllegalArgumentException("Not a Phase 6 summary field: " + fieldCode);
        }
        return session.getSummaryMetadata().get(fieldCode);
    }
}
