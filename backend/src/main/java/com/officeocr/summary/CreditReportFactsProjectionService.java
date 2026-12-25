package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.entity.UploadedDocument;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.validation.FieldValidationService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Shared projection & consistency service ensuring direct credit bureau fields
 * (PCIBIL'/PCIBILDATE', PCRIF'/PCRIFDATE', FCCIBIL'/FCDATE', FCRIF'/FCRIFDATE')
 * and their generated briefs (PCIBILBRIEF', PCRIFBRIEF', FCBRIEF', FCRIFBRIEF')
 * derive from the exact same verified structured report facts.
 */
@Service
public class CreditReportFactsProjectionService {

    private static final Logger log = LoggerFactory.getLogger(CreditReportFactsProjectionService.class);
    private static final DateTimeFormatter SLASH_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DASH_DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    public record PersonalCibilFacts(
            String clientSessionId,
            String personId,
            String documentId,
            String sourceDocument,
            Integer pageNumber,
            String score,
            LocalDate reportDate,
            String reportReference,
            Integer totalAccounts,
            Integer openAccounts,
            BigDecimal outstandingBalance,
            BigDecimal currentOverdue,
            Boolean historicalOverdueDetected,
            Boolean historicalOverdueVerifiedAbsent,
            boolean identityVerified,
            double confidence,
            String validationStatus
    ) {}

    private record BureauProjectionSpec(
            String bureau,
            String scope,
            String docType,
            String entityType,
            String scoreFieldCode,
            String dateFieldCode,
            String briefFieldCode,
            String scoreSemantic,
            String dateSemantic,
            DateTimeFormatter dateFormat
    ) {}

    private static final List<BureauProjectionSpec> SPECS = List.of(
            new BureauProjectionSpec("CIBIL", "PERSONAL", "PERSONAL_CIBIL", "PROPRIETOR",
                    "PCIBIL'", "PCIBILDATE'", "PCIBILBRIEF'", "PERS_CIBIL_SCORE", "PERS_CIBIL_DATE", SLASH_DATE),
            new BureauProjectionSpec("CRIF", "PERSONAL", "PERSONAL_CRIF", "PROPRIETOR",
                    "PCRIF'", "PCRIFDATE'", "PCRIFBRIEF'", "PERS_CRIF_SCORE", "PERS_CRIF_DATE", SLASH_DATE),
            new BureauProjectionSpec("CIBIL", "COMMERCIAL", "COMMERCIAL_CIBIL", "FIRM",
                    "FCCIBIL'", "FCDATE'", "FCBRIEF'", "COMM_CIBIL_CMR", "COMM_CIBIL_DATE", DASH_DATE),
            new BureauProjectionSpec("CRIF", "COMMERCIAL", "COMMERCIAL_CRIF", "FIRM",
                    "FCRIF'", "FCRIFDATE'", "FCRIFBRIEF'", "COMM_CRIF_SCORE", "COMM_CRIF_DATE", DASH_DATE)
    );

    private final CreditReportFactsAggregator factsAggregator;
    private final FieldNormalizationService normalizationService;
    private final FieldValidationService validationService;

    public CreditReportFactsProjectionService(
            CreditReportFactsAggregator factsAggregator,
            FieldNormalizationService normalizationService,
            FieldValidationService validationService
    ) {
        this.factsAggregator = factsAggregator;
        this.normalizationService = normalizationService;
        this.validationService = validationService;
    }

    /**
     * Resolves the single authoritative PersonalCibilFacts record for the proprietor
     * from verified structured credit report facts.
     */
    public PersonalCibilFacts resolvePersonalCibilFacts(ProcessingSession session) {
        if (session == null) return null;
        var selected = factsAggregator.selectForBureau(session, "CIBIL", "PERSONAL");
        CreditReportFactsDto dto = selected.primaryReport();
        if (dto == null) return null;

        String cleanDocName = cleanSourceDocName(dto.sourceDocument());
        String docId = resolveDocumentId(session, cleanDocName);
        Integer pageNum = (dto.pageNumbers() != null && !dto.pageNumbers().isEmpty()) ? dto.pageNumbers().get(0) : 1;
        LocalDate parsedDate = dto.reportDate() != null ? normalizationService.parseUnambiguousDate(dto.reportDate()) : null;
        BigDecimal outstanding = parseBigDecimal(dto.outstandingAmount());
        BigDecimal curOverdue = parseBigDecimal(dto.currentOverdue());

        return new PersonalCibilFacts(
                session.getSessionId(),
                session.getProprietorPanResolved() != null ? session.getProprietorPanResolved() : session.getProprietorNameResolved(),
                docId,
                cleanDocName,
                pageNum,
                dto.scoreOrRank(),
                parsedDate,
                dto.reportReference(),
                dto.totalAccounts(),
                dto.activeAccounts(),
                outstanding,
                curOverdue,
                dto.historicalOverdueDetected(),
                dto.historicalOverdueVerifiedAbsent(),
                selected.identityVerified(),
                selected.identityVerified() ? 0.92 : 0.85,
                (dto.scoreOrRank() != null && parsedDate != null) ? "VALIDATED" : "NEEDS_REVIEW"
        );
    }

    /**
     * Projects verified structured bureau facts into direct score and date fields whenever
     * those direct fields are missing/unaccepted, ensuring PCIBIL', PCIBILDATE', PCRIF',
     * PCRIFDATE', FCCIBIL', FCDATE', FCRIF', and FCRIFDATE' never lag behind their briefs.
     */
    public void projectDirectFieldsFromFacts(ProcessingSession session) {
        if (session == null) return;
        for (BureauProjectionSpec spec : SPECS) {
            var selected = factsAggregator.selectForBureau(session, spec.bureau(), spec.scope());
            CreditReportFactsDto facts = selected.primaryReport();
            if (facts == null) continue;

            String cleanDocName = cleanSourceDocName(facts.sourceDocument());
            String docId = resolveDocumentId(session, cleanDocName);
            Integer pageNum = (facts.pageNumbers() != null && !facts.pageNumbers().isEmpty()) ? facts.pageNumbers().get(0) : 1;
            double conf = selected.identityVerified() ? 0.92 : 0.85;

            // Project Score (respecting confirmed COMMERCIAL_CRIF -> PCRIF' policy)
            boolean skipPcrifForCommercialPolicy = "PCRIF'".equals(spec.scoreFieldCode())
                    && "COMMERCIAL_CRIF".equalsIgnoreCase(session.getPcrifSourcePolicy())
                    && session.isPcrifPolicyConfirmed();
            if (!skipPcrifForCommercialPolicy && facts.scoreOrRank() != null && !facts.scoreOrRank().isBlank()) {
                projectSingleField(
                        session,
                        spec.scoreFieldCode(),
                        spec.scoreSemantic(),
                        spec.entityType(),
                        spec.docType(),
                        facts.scoreOrRank().trim(),
                        cleanDocName,
                        docId,
                        pageNum,
                        conf,
                        selected.identityVerified(),
                        "Score projected from verified " + spec.scope() + " " + spec.bureau() + " structured report facts"
                );
            }

            // Project Report Date
            if (facts.reportDate() != null && !facts.reportDate().isBlank()) {
                LocalDate parsedDate = normalizationService.parseUnambiguousDate(facts.reportDate());
                String formattedDate = parsedDate != null ? parsedDate.format(spec.dateFormat()) : facts.reportDate().trim();
                boolean projected = projectSingleField(
                        session,
                        spec.dateFieldCode(),
                        spec.dateSemantic(),
                        spec.entityType(),
                        spec.docType(),
                        formattedDate,
                        cleanDocName,
                        docId,
                        pageNum,
                        conf,
                        selected.identityVerified(),
                        "Report date projected from verified " + spec.scope() + " " + spec.bureau() + " structured report facts"
                );
                if (projected) {
                    if ("PCIBILDATE'".equals(spec.dateFieldCode())) {
                        session.setOriginalPersonalCibilDate(formattedDate);
                    } else if ("PCRIFDATE'".equals(spec.dateFieldCode())) {
                        session.setOriginalPersonalCrifDate(formattedDate);
                    }
                }
            }
        }
    }

    /**
     * Post-summary consistency check: verifies every direct bureau score & date field matches
     * the score & date used by its corresponding summary brief. Reconciles any missing direct field
     * immediately and logs a diagnostic warning if an inconsistency is detected.
     */
    public void enforceSummaryConsistency(ProcessingSession session) {
        if (session == null) return;
        for (BureauProjectionSpec spec : SPECS) {
            ExtractedField brief = session.getFields().get(spec.briefFieldCode());
            if (brief == null || brief.getValue() == null || brief.getValue().isBlank()) continue;

            var selected = factsAggregator.selectForBureau(session, spec.bureau(), spec.scope());
            CreditReportFactsDto facts = selected.primaryReport();
            if (facts == null) continue;

            ExtractedField scoreField = session.getFields().get(spec.scoreFieldCode());
            ExtractedField dateField = session.getFields().get(spec.dateFieldCode());

            boolean scoreMissing = scoreField != null && scoreField.isEnabled()
                    && (scoreField.getValue() == null || scoreField.getValue().isBlank());
            boolean dateMissing = dateField != null && dateField.isEnabled()
                    && (dateField.getValue() == null || dateField.getValue().isBlank());

            if (scoreMissing || dateMissing) {
                log.warn("session={} brief={} event=summary_direct_field_mismatch scoreMissing={} dateMissing={} action=reconciling_from_facts",
                        session.getSessionId(), spec.briefFieldCode(), scoreMissing, dateMissing);
                projectDirectFieldsFromFacts(session);
            }

            // Record diagnostic warning if direct field still disagrees with structured facts after reconciliation
            if (scoreField != null && scoreField.getValue() != null && facts.scoreOrRank() != null
                    && !"PCRIF'".equals(spec.scoreFieldCode())
                    && !normalizeToken(scoreField.getValue()).equals(normalizeToken(facts.scoreOrRank()))) {
                String warn = "Consistency notice: " + spec.scoreFieldCode() + " (" + scoreField.getValue()
                        + ") differs from " + spec.briefFieldCode() + " structured score (" + facts.scoreOrRank() + ").";
                if (!scoreField.getWarnings().contains(warn)) {
                    scoreField.getWarnings().add(warn);
                }
            }
        }
    }

    private boolean projectSingleField(
            ProcessingSession session,
            String fieldCode,
            String semanticField,
            String entityType,
            String docType,
            String rawValue,
            String sourceDocName,
            String docId,
            Integer pageNumber,
            double confidence,
            boolean identityVerified,
            String evidenceText
    ) {
        ExtractedField field = session.getFields().get(fieldCode);
        if (field == null || !field.isEnabled()) return false;
        if (isEmployeeProtected(field)) return false;

        // Only populate when direct field is missing/empty (do not overwrite an already valid extracted value)
        if (field.getValue() != null && !field.getValue().isBlank()
                && ("VALIDATED".equals(field.getValidationStatus()) || "EXTRACTED".equals(field.getStatus()))) {
            return false;
        }

        var outcome = validationService.validate(fieldCode, rawValue);
        if ("INVALID".equals(outcome.status()) || outcome.normalizedValue() == null || outcome.normalizedValue().isBlank()) {
            return false;
        }

        SourceEvidence ev = new SourceEvidence(
                docId,
                sourceDocName,
                pageNumber,
                evidenceText,
                "STRUCTURED_BUREAU_FACTS",
                confidence,
                null,
                docType,
                semanticField,
                null,
                identityVerified ? "MATCHED" : "UNVERIFIED",
                null, null, null, null,
                "structured_facts_projection"
        );

        FieldCandidate cand = new FieldCandidate(
                UUID.randomUUID().toString(),
                fieldCode,
                semanticField,
                entityType,
                rawValue,
                outcome.normalizedValue(),
                ev,
                outcome.status(),
                new ArrayList<>(outcome.warnings())
        );
        cand.setSourcePriority(100);
        cand.setConfidenceScore(confidence);
        cand.setMatchedEntity("PROPRIETOR".equals(entityType)
                ? session.getProprietorNameResolved()
                : session.getFirmNameResolved());
        cand.setValidationReason("Projected from verified " + docType + " structured facts");

        // Preserve any existing rejected candidates for Inspect, placing verified structured candidate first
        field.getCandidates().add(0, cand);
        field.setValue(outcome.normalizedValue());
        field.setSourceDocument(sourceDocName);
        field.setConfidenceScore(confidence);
        field.setMatchedEntity(cand.getMatchedEntity());
        field.setValidationReason(cand.getValidationReason());
        if ("REVIEW_REQUIRED".equals(outcome.status())) {
            field.setStatus("AMBIGUOUS");
            field.setValidationStatus("NEEDS_REVIEW");
            field.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
        } else {
            field.setStatus("EXTRACTED");
            field.setValidationStatus("VALIDATED");
            field.setEmployeeVerificationStatus("PENDING_REVIEW");
        }
        field.setWarnings(new ArrayList<>(outcome.warnings()));
        return true;
    }

    private boolean isEmployeeProtected(ExtractedField ef) {
        return "CONFIRMED".equals(ef.getStatus())
                || "APPROVED".equals(ef.getStatus())
                || "CORRECTED".equals(ef.getStatus())
                || "APPROVED".equalsIgnoreCase(ef.getEmployeeVerificationStatus())
                || "CORRECTED".equalsIgnoreCase(ef.getEmployeeVerificationStatus())
                || "MANUALLY_CORRECTED".equalsIgnoreCase(ef.getEmployeeVerificationStatus());
    }

    private String cleanSourceDocName(String raw) {
        if (raw == null || raw.isBlank()) return "Credit Report";
        int idx = raw.indexOf(" [GST:");
        return idx > 0 ? raw.substring(0, idx).trim() : raw.trim();
    }

    private String resolveDocumentId(ProcessingSession session, String filename) {
        if (session == null || filename == null) return "structured-facts";
        return session.getDocuments().stream()
                .filter(d -> filename.equalsIgnoreCase(d.getOriginalFilename()))
                .map(UploadedDocument::getDocumentId)
                .findFirst()
                .orElse("structured-facts");
    }

    private BigDecimal parseBigDecimal(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            String cleaned = raw.replaceAll("[^0-9.\\-]", "");
            if (cleaned.isEmpty() || "-".equals(cleaned)) return null;
            return new BigDecimal(cleaned);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private String normalizeToken(String s) {
        return Objects.toString(s, "").replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }
}

