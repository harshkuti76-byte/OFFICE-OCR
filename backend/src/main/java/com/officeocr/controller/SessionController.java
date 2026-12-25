package com.officeocr.controller;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.officeocr.client.OcrServiceClient.RenderedPage;
import com.officeocr.conflict.ConflictResolutionService;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldConflict;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SummaryEvidence;
import com.officeocr.entity.UploadedDocument;
import com.officeocr.excel.ExcelExportService;
import com.officeocr.guarantor.GuarantorExtractionService;
import com.officeocr.guarantor.GuarantorFieldRegistryService;
import com.officeocr.service.CorrectionStoreService;
import com.officeocr.service.DocumentUploadService;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.service.ProcessingCleanupService;
import com.officeocr.service.ProcessingJobService;
import com.officeocr.service.ProcessingSessionService;
import com.officeocr.summary.SummaryGenerationService;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import java.util.concurrent.TimeUnit;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/sessions")
public class SessionController {

    private final ProcessingSessionService sessionService;
    private final DocumentUploadService uploadService;
    private final ProcessingJobService jobService;
    private final ConflictResolutionService conflictService;
    private final ExcelExportService exportService;
    private final ProcessingCleanupService cleanupService;
    private final FieldRegistryService registryService;
    private final CorrectionStoreService correctionStoreService;
    private final SummaryGenerationService summaryGenerationService;
    private final GuarantorFieldRegistryService guarantorRegistryService;
    private final GuarantorExtractionService guarantorExtractionService;

    @Autowired
    public SessionController(
            ProcessingSessionService sessionService,
            DocumentUploadService uploadService,
            ProcessingJobService jobService,
            ConflictResolutionService conflictService,
            ExcelExportService exportService,
            ProcessingCleanupService cleanupService,
            FieldRegistryService registryService,
            CorrectionStoreService correctionStoreService,
            SummaryGenerationService summaryGenerationService,
            GuarantorFieldRegistryService guarantorRegistryService,
            GuarantorExtractionService guarantorExtractionService
    ) {
        this.sessionService = sessionService;
        this.uploadService = uploadService;
        this.jobService = jobService;
        this.conflictService = conflictService;
        this.exportService = exportService;
        this.cleanupService = cleanupService;
        this.registryService = registryService;
        this.correctionStoreService = correctionStoreService;
        this.summaryGenerationService = summaryGenerationService;
        this.guarantorRegistryService = guarantorRegistryService;
        this.guarantorExtractionService = guarantorExtractionService;
    }

    public SessionController(
            ProcessingSessionService sessionService,
            DocumentUploadService uploadService,
            ProcessingJobService jobService,
            ConflictResolutionService conflictService,
            ExcelExportService exportService,
            ProcessingCleanupService cleanupService,
            FieldRegistryService registryService,
            CorrectionStoreService correctionStoreService
    ) {
        this(sessionService, uploadService, jobService, conflictService, exportService,
                cleanupService, registryService, correctionStoreService, null, null, null);
    }

    public SessionController(
            ProcessingSessionService sessionService,
            DocumentUploadService uploadService,
            ProcessingJobService jobService,
            ConflictResolutionService conflictService,
            ExcelExportService exportService,
            ProcessingCleanupService cleanupService,
            FieldRegistryService registryService
    ) {
        this(sessionService, uploadService, jobService, conflictService, exportService,
                cleanupService, registryService, new CorrectionStoreService(), null, null, null);
    }

    public record CreateSessionResponse(
            String session_id,
            String access_token,
            String created_at,
            String status,
            List<UploadedDocument> uploaded_documents,
            Collection<ExtractedField> fields
    ) {}

    public record ConflictResolveRequest(Map<String, String> resolutions) {}

    public record ReviewRequest(Map<String, String> values) {}

    public record PcrifPolicyRequest(String policy, Boolean confirmed) {}

    public record FieldActionRequest(
            @JsonAlias({"field_code", "fieldCode"}) String fieldCode,
            String action,
            @JsonAlias({"candidate_id", "candidateId"}) String candidateId,
            @JsonAlias({"manual_value", "manualValue"}) String manualValue,
            String reason
    ) {}

    public record ReextractFieldRequest(
            @JsonAlias({"field_code", "fieldCode"}) String fieldCode,
            @JsonAlias({"document_id", "documentId"}) String documentId,
            @JsonAlias({"page_number", "pageNumber"}) Integer pageNumber,
            List<Double> bbox
    ) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CreateSessionResponse createSession() {
        var created = sessionService.createSession();
        ProcessingSession s = created.session();
        return new CreateSessionResponse(
                s.getSessionId(),
                created.accessToken(),
                s.getCreatedAt(),
                s.getStatus().name(),
                s.getDocuments(),
                s.getFields().values()
        );
    }

    @GetMapping("/{id}")
    public ProcessingSession getSession(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        return sessionService.authorize(id, token);
    }

    @PostMapping("/{id}/documents")
    public Map<String, Object> uploadDocuments(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestParam("files") List<MultipartFile> files
    ) throws IOException {
        var res = uploadService.upload(id, token, files);
        return Map.of(
                "session_id", id,
                "uploaded", res.uploaded(),
                "duplicates", res.duplicates(),
                "rejected", List.of(),
                "total_documents", res.totalDocuments()
        );
    }

    @GetMapping("/{id}/documents")
    public Map<String, Object> listDocuments(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        return Map.of(
                "session_id", id,
                "total_documents", s.getDocuments().size(),
                "documents", s.getDocuments()
        );
    }

    @DeleteMapping("/{id}/documents/{documentId}")
    public Map<String, Object> deleteDocument(
            @PathVariable String id,
            @PathVariable String documentId,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        uploadService.deleteDocument(id, token, documentId);
        ProcessingSession s = sessionService.authorize(id, token);
        return Map.of(
                "session_id", id,
                "document_id", documentId,
                "deleted", true,
                "total_documents", s.getDocuments().size()
        );
    }

    @PostMapping("/{id}/process")
    public Map<String, Object> process(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        jobService.startProcessing(id, token);
        return Map.of("session_id", id, "status", "QUEUED");
    }

    @GetMapping("/{id}/progress")
    public Map<String, Object> progress(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        return Map.of(
                "session_id", id,
                "status", s.getStatus().name(),
                "progress", s.getProgressPercent(),
                "stage", s.getProgressStage(),
                "cancelled", s.isCancelled(),
                "errors", s.getErrors()
        );
    }

    @GetMapping("/{id}/fields")
    public Map<String, Object> fields(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        return Map.of(
                "session_id", id,
                "status", s.getStatus().name(),
                "total_fields", s.getFields().size(),
                "fields", s.getFields().values()
        );
    }

    @GetMapping("/{id}/extraction-summary")
    public Map<String, Object> extractionSummary(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        var baseValues = s.getFields().values();
        List<ExtractedField> allValues = new java.util.ArrayList<>(baseValues);
        int activeGuarantors = 0;
        for (int g = 1; g <= 3; g++) {
            var gVals = s.getGuarantorFields(g).values();
            boolean active = gVals.stream().anyMatch(f ->
                    (f.getValue() != null && !f.getValue().isBlank())
                    || !f.getCandidates().isEmpty()
                    || "CONFLICT_PENDING".equals(f.getStatus())
                    || "CONFIRMED".equals(f.getStatus())
                    || "APPROVED".equals(f.getStatus())
            );
            if (active) {
                activeGuarantors++;
                allValues.addAll(gVals);
            }
        }
        long extractedCount = allValues.stream().filter(f -> "EXTRACTED".equals(f.getStatus())).count();
        long calculatedCount = allValues.stream().filter(f -> "CALCULATED".equals(f.getStatus())).count();
        long validatedCount = allValues.stream().filter(f -> f.isEnabled() && "VALIDATED".equals(f.getValidationStatus())).count();
        long confirmedCount = allValues.stream().filter(f -> f.isEnabled() && ("CONFIRMED".equals(f.getValidationStatus()) || "CONFIRMED".equals(f.getStatus()) || "APPROVED".equals(f.getStatus()))).count();
        long invalidCount = allValues.stream().filter(f -> f.isEnabled() && ("INVALID".equals(f.getValidationStatus()) || "INVALID".equals(f.getStatus()))).count();
        long needsReviewCount = allValues.stream().filter(f -> f.isEnabled() && ("NEEDS_REVIEW".equals(f.getValidationStatus()) || "STALE".equals(f.getStatus()) || "REVIEW_REQUIRED".equals(f.getStatus()))).count();
        long missingCount = allValues.stream().filter(f -> "MISSING".equals(f.getStatus()) || "MISSING_DATA".equals(f.getStatus())).count();
        long ambiguousCount = allValues.stream().filter(f -> "AMBIGUOUS".equals(f.getStatus())).count();
        long conflictCount = allValues.stream().filter(f -> "CONFLICT_PENDING".equals(f.getStatus())).count();
        long generatedSummaryCount = baseValues.stream()
                .filter(f -> registryService.isSummaryField(f.getFieldCode())
                        && ("GENERATED".equals(f.getStatus())
                            || "GENERATED_SUMMARY".equals(f.getStatus())
                            || "CONFIRMED".equals(f.getStatus())
                            || "APPROVED".equals(f.getStatus())))
                .count();
        long summaryPendingReviewCount = baseValues.stream()
                .filter(f -> registryService.isSummaryField(f.getFieldCode())
                        && ("PENDING_REVIEW".equals(f.getEmployeeVerificationStatus())
                            || "CONFIRMATION_REQUIRED".equals(f.getEmployeeVerificationStatus())
                            || "REVIEW_REQUIRED".equals(f.getStatus())
                            || "STALE".equals(f.getStatus())))
                .count();
        long staleSummaryCount = baseValues.stream()
                .filter(f -> registryService.isSummaryField(f.getFieldCode()) && "STALE".equals(f.getStatus()))
                .count();
        long deferredCount = allValues.stream().filter(f -> "DEFERRED_SUMMARY".equals(f.getStatus())).count();
        long disabledCount = allValues.stream().filter(f -> "DISABLED".equals(f.getStatus())).count();
        long failedCount = allValues.stream().filter(f -> "EXTRACTION_FAILED".equals(f.getStatus())).count();
        long totalCandidates = allValues.stream().mapToLong(f -> f.getCandidates().size()).sum();
        long failedDocs = s.getDocuments().stream().filter(d -> "FAILED".equals(d.getStatus())).count();

        boolean hasPendingReadinessIssues = !s.getConflicts().isEmpty()
                || conflictCount > 0
                || invalidCount > 0
                || ambiguousCount > 0
                || needsReviewCount > 0
                || missingCount > 0
                || allValues.stream().anyMatch(f -> f.isEnabled()
                        && ("DEFAULT".equals(f.getStatus()) || "CONFIRMATION_REQUIRED".equals(f.getEmployeeVerificationStatus())));
        String effectiveStatus = ("READY_FOR_EXPORT".equals(s.getStatus().name()) && hasPendingReadinessIssues)
                ? "REVIEW_REQUIRED"
                : s.getStatus().name();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", id);
        out.put("status", effectiveStatus);
        out.put("total_fields", allValues.size());
        out.put("enabled_fields", allValues.stream().filter(ExtractedField::isEnabled).count());
        out.put("active_guarantors", activeGuarantors);
        out.put("disabled_fields", disabledCount);
        out.put("direct_extraction_fields", registryService.getDirectCount());
        out.put("calculated_fields", registryService.getCalculatedCount());
        out.put("deferred_summary_fields", deferredCount);
        out.put("summary_fields_total", registryService.getSummaryCount());
        out.put("generated_summary_fields", generatedSummaryCount);
        out.put("summary_pending_review_fields", summaryPendingReviewCount);
        out.put("stale_summary_fields", staleSummaryCount);
        out.put("extracted_fields", extractedCount);
        out.put("calculated_fields_populated", calculatedCount);
        out.put("validated_fields", validatedCount);
        out.put("confirmed_fields", confirmedCount);
        out.put("invalid_fields", invalidCount);
        out.put("needs_review_fields", needsReviewCount);
        out.put("missing_fields", missingCount);
        out.put("ambiguous_fields", ambiguousCount);
        out.put("conflict_pending_fields", conflictCount);
        out.put("extraction_failed_fields", failedCount);
        out.put("total_documents", s.getDocuments().size());
        out.put("failed_documents", failedDocs);
        out.put("total_candidates", totalCandidates);
        out.put("credit_facts_count", s.getCreditReportFacts().size());
        out.put("background_facts_count", s.getBackgroundFacts().size());
        out.put("corrections_count", s.getCorrections().size());
        out.put("ocr_duration_ms", s.getOcrDurationMs());
        out.put("validation_duration_ms", s.getValidationDurationMs());
        out.put("summary_generation_duration_ms", s.getSummaryGenerationDurationMs());
        out.put("firm_identity_verified", s.isFirmIdentityVerified());
        out.put("proprietor_identity_verified", s.isProprietorIdentityVerified());
        out.put("firm_name_resolved", s.getFirmNameResolved());
        out.put("factory_address_follows_registered", s.isFactoryAddressFollowsRegistered());
        if (s.getOriginalPersonalCibilDate() != null) {
            out.put("original_personal_cibil_date", s.getOriginalPersonalCibilDate());
        }
        if (s.getOriginalPersonalCrifDate() != null) {
            out.put("original_personal_crif_date", s.getOriginalPersonalCrifDate());
        }
        if (s.getProprietorNameResolved() != null) {
            out.put("proprietor_name_resolved", s.getProprietorNameResolved());
        }
        out.put("pcrif_source_policy", s.getPcrifSourcePolicy());
        out.put("pcrif_policy_confirmed", s.isPcrifPolicyConfirmed());
        if (s.getOriginalCommercialCrifScore() != null) {
            out.put("original_commercial_crif_score", s.getOriginalCommercialCrifScore());
        }
        if (s.getOriginalPersonalCrifScore() != null) {
            out.put("original_personal_crif_score", s.getOriginalPersonalCrifScore());
        }
        return out;
    }

    @GetMapping("/{id}/fields/{fieldCode}/evidence")
    public Map<String, Object> fieldEvidence(
            @PathVariable String id,
            @PathVariable String fieldCode,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        return buildEvidenceResponse(id, fieldCode, token);
    }

    @GetMapping("/{id}/fields/evidence")
    public Map<String, Object> fieldEvidenceQuery(
            @PathVariable String id,
            @RequestParam("fieldCode") String fieldCode,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        return buildEvidenceResponse(id, fieldCode, token);
    }

    private Map<String, Object> buildEvidenceResponse(String id, String fieldCode, String token) {
        ProcessingSession s = sessionService.authorize(id, token);
        ExtractedField ef = s.getFields().get(fieldCode);
        if (ef == null) {
            throw new IllegalArgumentException("Unknown field code: " + fieldCode);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", id);
        out.put("row_number", ef.getRowNumber());
        out.put("field_code", ef.getFieldCode());
        out.put("description", ef.getDescription());
        out.put("status", ef.getStatus());
        out.put("validation_status", ef.getValidationStatus());
        out.put("validation_reason", ef.getValidationReason());
        out.put("confidence_score", ef.getConfidenceScore());
        out.put("matched_entity", ef.getMatchedEntity());
        out.put("employee_verification_status", ef.getEmployeeVerificationStatus());
        out.put("value", ef.getValue());
        out.put("source_document", ef.getSourceDocument());
        String resolvedDocId = null;
        if (!ef.getCandidates().isEmpty() && ef.getCandidates().get(0).getEvidence() != null) {
            String evName = ef.getCandidates().get(0).getEvidence().documentName();
            if (evName != null) {
                resolvedDocId = s.getDocuments().stream()
                        .filter(d -> evName.equalsIgnoreCase(d.getOriginalFilename()))
                        .map(UploadedDocument::getDocumentId)
                        .findFirst()
                        .orElse(null);
            }
        }
        out.put("resolved_document_id", resolvedDocId);
        out.put("warnings", ef.getWarnings());
        out.put("candidates", ef.getCandidates());
        return out;
    }

    @PostMapping("/{id}/fields/action")
    public Map<String, Object> applyFieldAction(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody FieldActionRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        String code = body.fieldCode() == null ? "" : body.fieldCode().trim().toUpperCase(java.util.Locale.ROOT);
        ExtractedField updated;
        if (guarantorExtractionService != null && code.matches("^G[1-3][A-Z0-9]+'?'?$")) {
            updated = guarantorExtractionService.applyGuarantorFieldAction(
                    s,
                    body.fieldCode(),
                    body.action(),
                    body.candidateId(),
                    body.manualValue(),
                    body.reason()
            );
        } else {
            updated = conflictService.applyFieldAction(
                    s,
                    body.fieldCode(),
                    body.action(),
                    body.candidateId(),
                    body.manualValue(),
                    body.reason()
            );
        }
        sessionService.save(s);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", id);
        out.put("status", s.getStatus().name());
        out.put("remaining_conflicts", s.getConflicts().size());
        out.put("field", updated);
        return out;
    }

    @PostMapping("/{id}/fields/reextract")
    public Map<String, Object> reextractField(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody ReextractFieldRequest body
    ) {
        return jobService.reextractField(
                id,
                token,
                body.fieldCode(),
                body.documentId(),
                body.pageNumber(),
                body.bbox()
        );
    }

    @GetMapping("/{id}/documents/{docId}/pages/{page}/image")
    public ResponseEntity<byte[]> documentPageImage(
            @PathVariable String id,
            @PathVariable String docId,
            @PathVariable int page,
            @RequestParam(value = "scale", required = false) Double scale,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        RenderedPage rendered = jobService.renderDocumentPage(id, token, docId, page, scale);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(300, TimeUnit.SECONDS).cachePrivate());
        if (rendered.pageWidth() != null) {
            builder.header("X-Page-Width", String.valueOf(rendered.pageWidth()));
        }
        if (rendered.pageHeight() != null) {
            builder.header("X-Page-Height", String.valueOf(rendered.pageHeight()));
        }
        return builder.body(rendered.imageBytes());
    }

    @GetMapping("/{id}/corrections")
    public Map<String, Object> listCorrections(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        return Map.of(
                "session_id", id,
                "corrections", correctionStoreService.getSessionCorrections(s)
        );
    }

    public record SummaryActionRequest(
            @JsonAlias({"field_code", "fieldCode"}) String fieldCode,
            String action,
            @JsonAlias({"edited_text", "editedText", "manual_value", "manualValue"}) String editedText,
            String reason
    ) {}

    @PostMapping("/{id}/summaries/generate")
    public Map<String, Object> generateAllSummaries(
            @PathVariable String id,
            @RequestParam(value = "force", defaultValue = "false") boolean force,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        summaryGenerationService.generateAllSummaries(s, force);
        List<ExtractedField> summaryFields = SummaryGenerationService.SUMMARY_CODES.stream()
                .map(c -> s.getFields().get(c))
                .filter(java.util.Objects::nonNull)
                .toList();
        return Map.of(
                "session_id", id,
                "status", s.getStatus().name(),
                "summary_generation_duration_ms", s.getSummaryGenerationDurationMs(),
                "summaries", summaryFields
        );
    }

    @PostMapping("/{id}/summaries/generate-one")
    public Map<String, Object> generateOneSummary(
            @PathVariable String id,
            @RequestParam("fieldCode") String fieldCode,
            @RequestParam(value = "force", defaultValue = "true") boolean force,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        ExtractedField updated = summaryGenerationService.generateSingleSummary(s, fieldCode, force);
        return Map.of(
                "session_id", id,
                "field", updated,
                "evidence", s.getSummaryMetadata().getOrDefault(fieldCode, new SummaryEvidence())
        );
    }

    @GetMapping("/{id}/summaries/evidence")
    public Map<String, Object> summaryEvidence(
            @PathVariable String id,
            @RequestParam("fieldCode") String fieldCode,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        ExtractedField ef = s.getFields().get(fieldCode);
        if (ef == null || !registryService.isSummaryField(fieldCode)) {
            throw new IllegalArgumentException("Not a Phase 6 summary field: " + fieldCode);
        }
        SummaryEvidence se = summaryGenerationService.getSummaryEvidence(s, fieldCode);
        Map<String, String> docIdsByName = new LinkedHashMap<>();
        if (se != null && se.getSourceDocuments() != null) {
            for (String dn : se.getSourceDocuments()) {
                s.getDocuments().stream()
                        .filter(d -> dn.equalsIgnoreCase(d.getOriginalFilename()))
                        .findFirst()
                        .ifPresent(d -> docIdsByName.put(dn, d.getDocumentId()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", id);
        out.put("field", ef);
        out.put("summary_evidence", se != null ? se : new SummaryEvidence());
        out.put("resolved_document_ids", docIdsByName);
        return out;
    }

    @PostMapping("/{id}/summaries/action")
    public Map<String, Object> summaryAction(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody SummaryActionRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        ExtractedField updated = summaryGenerationService.applySummaryAction(
                s,
                body.fieldCode(),
                body.action(),
                body.editedText(),
                body.reason()
        );
        sessionService.save(s);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", id);
        out.put("status", s.getStatus().name());
        out.put("field", updated);
        out.put("summary_evidence", s.getSummaryMetadata().getOrDefault(body.fieldCode(), new SummaryEvidence()));
        return out;
    }

    @GetMapping("/{id}/conflicts")
    public Map<String, Object> conflicts(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        List<FieldConflict> list = s.getConflicts();
        return Map.of("session_id", id, "conflicts", list);
    }

    @PostMapping("/{id}/conflicts/resolve")
    public Map<String, Object> resolveConflicts(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody ConflictResolveRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        conflictService.resolveConflicts(s, body.resolutions());
        return Map.of(
                "session_id", id,
                "remaining_conflicts", s.getConflicts().size(),
                "status", s.getStatus().name()
        );
    }

    @PostMapping("/{id}/pcrif-policy")
    public Map<String, Object> setPcrifPolicy(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody PcrifPolicyRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        String policy = body.policy() == null ? "PERSONAL_CRIF" : body.policy().trim().toUpperCase(java.util.Locale.ROOT);
        if (!"PERSONAL_CRIF".equals(policy) && !"COMMERCIAL_CRIF".equals(policy)) {
            throw new IllegalArgumentException("Unsupported PCRIF policy: " + policy);
        }
        boolean confirmed = Boolean.TRUE.equals(body.confirmed());
        s.setPcrifSourcePolicy(policy);
        s.setPcrifPolicyConfirmed(confirmed);

        ExtractedField pcrif = s.getFields().get("PCRIF'");
        if (pcrif != null && pcrif.isEnabled()) {
            if ("COMMERCIAL_CRIF".equals(policy) && confirmed && s.getOriginalCommercialCrifScore() != null) {
                pcrif.setValue(s.getOriginalCommercialCrifScore());
                pcrif.setStatus("APPROVED");
                pcrif.setEmployeeVerificationStatus("APPROVED");
                pcrif.setSourceDocument("Commercial CRIF Policy (" + s.getSessionId().substring(0, 8) + ")");
            } else if ("PERSONAL_CRIF".equals(policy)) {
                String pers = s.getOriginalPersonalCrifScore();
                pcrif.setValue(pers);
                pcrif.setStatus(pers == null ? "MISSING" : (confirmed ? "APPROVED" : "EXTRACTED"));
                pcrif.setEmployeeVerificationStatus(confirmed ? "APPROVED" : "PENDING_REVIEW");
            }
        }
        return Map.of(
                "session_id", id,
                "pcrif_source_policy", s.getPcrifSourcePolicy(),
                "pcrif_policy_confirmed", s.isPcrifPolicyConfirmed(),
                "pcrif_value", pcrif != null && pcrif.getValue() != null ? pcrif.getValue() : ""
        );
    }

    @PostMapping("/{id}/review")
    public Map<String, Object> review(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody ReviewRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        if (body.values() != null) {
            for (var entry : body.values().entrySet()) {
                if (registryService.isDisabled(entry.getKey())) {
                    throw new IllegalArgumentException("Disabled field cannot be modified: " + entry.getKey());
                }
            }
            conflictService.resolveConflicts(s, body.values());
        }
        return Map.of("saved", true, "status", s.getStatus().name());
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportExcel(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestParam(value = "draft", defaultValue = "false") boolean draft
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        byte[] xlsx = exportService.exportSessionWorkbook(s, draft);
        String suffix = draft ? "_DRAFT" : "";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + exportBaseName(s) + suffix + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(xlsx);
    }

    @GetMapping("/{id}/export.txt")
    public ResponseEntity<byte[]> exportTxt(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestParam(value = "draft", defaultValue = "false") boolean draft
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        byte[] txt = exportService.exportSessionTxt(s, draft);
        String suffix = draft ? "_DRAFT" : "";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + exportBaseName(s) + suffix + ".txt\"")
                .contentType(MediaType.parseMediaType("text/plain;charset=UTF-8"))
                .body(txt);
    }

    private String exportBaseName(ProcessingSession session) {
        String name = session.getFirmNameResolved();
        if (name == null || name.isBlank()) name = "office-ocr";
        String safe = name.replaceAll("[^\\p{L}\\p{N}._ -]", "_").trim();
        safe = safe.replaceAll("[. ]+$", "");
        return safe.isBlank() ? "office-ocr" : safe + "_" + java.time.LocalDate.now();
    }

    @PostMapping("/{id}/cancel")
    public Map<String, Object> cancel(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        jobService.cancelProcessing(id, token);
        return Map.of("cancelled", true);
    }

    public record GuarantorAssignRequest(
            @JsonAlias({"document_id", "documentId"}) String documentId,
            @JsonAlias({"guarantor_number", "guarantorNumber"}) int guarantorNumber
    ) {}

    @GetMapping("/{id}/guarantors")
    public Map<String, Object> listGuarantors(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        if (guarantorExtractionService != null) {
            guarantorExtractionService.ensureInitialized(s);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", id);
        out.put("total_fields", guarantorRegistryService != null ? guarantorRegistryService.getAllFields().size() : 42);
        out.put("g1_fields", s.getG1Fields().values());
        out.put("g2_fields", s.getG2Fields().values());
        out.put("g3_fields", s.getG3Fields().values());
        out.put("unassigned_documents", s.getUnassignedGuarantorDocuments());
        return out;
    }

    @PostMapping("/{id}/guarantors/assign")
    public Map<String, Object> assignGuarantorDocument(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody GuarantorAssignRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        if (body.guarantorNumber() < 1 || body.guarantorNumber() > 3) {
            throw new IllegalArgumentException("Guarantor number must be 1, 2, or 3");
        }
        s.getDocumentGuarantorOverrides().put(body.documentId(), body.guarantorNumber());
        s.getUnassignedGuarantorDocuments().remove(body.documentId());
        sessionService.save(s);
        return Map.of(
                "session_id", id,
                "document_id", body.documentId(),
                "guarantor_number", body.guarantorNumber(),
                "assigned", true
        );
    }

    @PostMapping("/{id}/guarantors/action")
    public Map<String, Object> guarantorFieldAction(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token,
            @RequestBody FieldActionRequest body
    ) {
        ProcessingSession s = sessionService.authorize(id, token);
        if (guarantorExtractionService == null) {
            throw new IllegalStateException("Guarantor extraction service unavailable");
        }
        ExtractedField updated = guarantorExtractionService.applyGuarantorFieldAction(
                s, body.fieldCode(), body.action(), body.candidateId(), body.manualValue(), body.reason()
        );
        sessionService.save(s);
        return Map.of(
                "session_id", id,
                "field", updated
        );
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> deleteSession(
            @PathVariable String id,
            @RequestHeader(value = "X-Session-Token", required = false) String token
    ) {
        cleanupService.deleteSession(id, token);
        return Map.of("session_id", id, "deleted", true);
    }
}

