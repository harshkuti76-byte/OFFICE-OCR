package com.officeocr.service;

import com.officeocr.client.OcrServiceClient;
import com.officeocr.client.OcrServiceClient.RenderedPage;
import com.officeocr.client.OcrServiceClient.UploadPayload;
import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobStatusDto;
import com.officeocr.dto.InternalOcrDtos.InternalReextractResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.ProcessingState;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.entity.UploadedDocument;
import com.officeocr.extraction.AddressNormalizationService;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.FirmIdentityService;
import com.officeocr.guarantor.GuarantorExtractionService;
import com.officeocr.guarantor.GuarantorExtractionService.GuarantorDocInput;
import com.officeocr.guarantor.GuarantorFilenameClassifier;
import com.officeocr.html.HtmlDocumentExtractor;
import com.officeocr.summary.BackgroundSummaryService;
import com.officeocr.summary.CreditSummaryService;
import com.officeocr.summary.SummaryGenerationService;
import com.officeocr.validation.CrossDocumentVerificationService;
import com.officeocr.validation.FieldConfidenceCalculator;
import com.officeocr.validation.FieldValidationService;
import com.officeocr.validation.SourcePriorityEngine;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class ProcessingJobService {

    private static final Logger log = LoggerFactory.getLogger(ProcessingJobService.class);

    private final ProcessingSessionService sessionService;
    private final DocumentStorageService storageService;
    private final OcrServiceClient ocrClient;
    private final FieldMappingService fieldMappingService;
    private final CandidateMergeService candidateMergeService;
    private final CreditSummaryService creditSummaryService;
    private final BackgroundSummaryService backgroundSummaryService;
    private final FieldRegistryService registryService;
    private final FieldValidationService validationService;
    private final SourcePriorityEngine sourcePriorityEngine;
    private final FieldConfidenceCalculator confidenceCalculator;
    private final CrossDocumentVerificationService crossDocService;
    private final SummaryGenerationService summaryGenerationService;
    private final HtmlDocumentExtractor htmlDocumentExtractor;
    private final GuarantorFilenameClassifier guarantorFilenameClassifier;
    private final GuarantorExtractionService guarantorExtractionService;
    private com.officeocr.summary.CreditReportFactsProjectionService factsProjectionService;

    @Autowired(required = false)
    public void setFactsProjectionService(com.officeocr.summary.CreditReportFactsProjectionService factsProjectionService) {
        this.factsProjectionService = factsProjectionService;
    }

    @Autowired
    public ProcessingJobService(
            ProcessingSessionService sessionService,
            DocumentStorageService storageService,
            OcrServiceClient ocrClient,
            FieldMappingService fieldMappingService,
            CandidateMergeService candidateMergeService,
            CreditSummaryService creditSummaryService,
            BackgroundSummaryService backgroundSummaryService,
            FieldRegistryService registryService,
            FieldValidationService validationService,
            SourcePriorityEngine sourcePriorityEngine,
            FieldConfidenceCalculator confidenceCalculator,
            CrossDocumentVerificationService crossDocService,
            SummaryGenerationService summaryGenerationService,
            HtmlDocumentExtractor htmlDocumentExtractor,
            GuarantorFilenameClassifier guarantorFilenameClassifier,
            GuarantorExtractionService guarantorExtractionService
    ) {
        this.sessionService = sessionService;
        this.storageService = storageService;
        this.ocrClient = ocrClient;
        this.fieldMappingService = fieldMappingService;
        this.candidateMergeService = candidateMergeService;
        this.creditSummaryService = creditSummaryService;
        this.backgroundSummaryService = backgroundSummaryService;
        this.registryService = registryService;
        this.validationService = validationService;
        this.sourcePriorityEngine = sourcePriorityEngine;
        this.confidenceCalculator = confidenceCalculator;
        this.crossDocService = crossDocService;
        this.summaryGenerationService = summaryGenerationService;
        this.htmlDocumentExtractor = htmlDocumentExtractor;
        this.guarantorFilenameClassifier = guarantorFilenameClassifier;
        this.guarantorExtractionService = guarantorExtractionService;
    }

    public ProcessingJobService(
            ProcessingSessionService sessionService,
            DocumentStorageService storageService,
            OcrServiceClient ocrClient,
            FieldMappingService fieldMappingService,
            CandidateMergeService candidateMergeService,
            CreditSummaryService creditSummaryService,
            BackgroundSummaryService backgroundSummaryService
    ) {
        this(
                sessionService,
                storageService,
                ocrClient,
                fieldMappingService,
                candidateMergeService,
                creditSummaryService,
                backgroundSummaryService,
                new FieldRegistryService(new com.fasterxml.jackson.databind.ObjectMapper()),
                new FieldValidationService(new FieldNormalizationService(), new AddressNormalizationService()),
                new SourcePriorityEngine(),
                new FieldConfidenceCalculator(),
                new CrossDocumentVerificationService(
                        new FirmIdentityService(new FieldNormalizationService()),
                        new FieldValidationService(new FieldNormalizationService(), new AddressNormalizationService())
                ),
                null,
                null,
                null,
                null
        );
    }

    public void startProcessing(String sessionId, String token) {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        if (session.getDocuments().isEmpty()) {
            throw new IllegalArgumentException("Upload at least one document before processing");
        }
        if (session.getStatus() == ProcessingState.QUEUED || session.getStatus() == ProcessingState.PROCESSING) {
            return;
        }

        session.setCancelled(false);
        session.getErrors().clear();
        session.setStatus(ProcessingState.QUEUED);
        session.setProgressPercent(5);
        session.setProgressStage("queued");
        log.info("session={} event=job_queued docs={}", sessionId, session.getDocuments().size());

        String idempotencyKey = sessionId + "-" + session.getDocuments().size() + "-" + UUID.randomUUID();
        List<UploadPayload> payloads = session.getDocuments().stream()
                .map(d -> new UploadPayload(
                        d.getOriginalFilename(),
                        storageService.readFile(sessionId, d.getStoredFilename())
                ))
                .toList();

        CompletableFuture.runAsync(() -> executeAsync(session, payloads, idempotencyKey));
    }

    private void executeAsync(ProcessingSession session, List<UploadPayload> payloads, String idempotencyKey) {
        try {
            long ocrStartNs = System.nanoTime();
            session.setStatus(ProcessingState.PROCESSING);
            session.setProgressStage("parsing_documents");
            session.setProgressPercent(15);

            List<InternalDocumentResultDto> mergedDocs = new ArrayList<>();
            List<String> mergedErrors = new ArrayList<>();
            List<UploadPayload> nonHtmlPayloads = new ArrayList<>();

            // Route HTML/HTM documents directly to pure-Java Jsoup parser (no Python OCR call unless embedded image requires it)
            for (int i = 0; i < payloads.size(); i++) {
                UploadPayload p = payloads.get(i);
                String lower = p.filename() == null ? "" : p.filename().toLowerCase(Locale.ROOT);
                boolean isHtml = lower.endsWith(".html") || lower.endsWith(".htm");
                if (isHtml && htmlDocumentExtractor != null) {
                    UploadedDocument uDoc = session.getDocuments().stream()
                            .filter(d -> d.getOriginalFilename().equals(p.filename()))
                            .findFirst()
                            .orElse(null);
                    String docId = uDoc != null ? uDoc.getDocumentId() : ("html-" + i);
                    String sha = uDoc != null ? uDoc.getSha256() : null;
                    var outcome = htmlDocumentExtractor.processHtmlDocument(docId, p.filename(), p.bytes(), sha, ocrClient);
                    mergedDocs.add(outcome.resultDto());
                    if (uDoc != null) {
                        uDoc.setDocumentType(outcome.resultDto().documentType());
                        uDoc.setPageCount(1);
                        uDoc.setExtractionMethod(outcome.extractionMethod());
                        uDoc.setValidationStatus(outcome.validationStatus());
                        uDoc.setSanitizedPreview(outcome.sanitizedPreview());
                        uDoc.setWarnings(outcome.warnings());
                        uDoc.setStatus("REVIEW_REQUIRED".equals(outcome.validationStatus()) ? "REVIEW_REQUIRED" : "OCR_COMPLETED");
                    }
                    if (!outcome.resultDto().errors().isEmpty()) {
                        mergedErrors.addAll(outcome.resultDto().errors());
                    }
                } else {
                    nonHtmlPayloads.add(p);
                }
            }

            if (!nonHtmlPayloads.isEmpty()) {
                session.setProgressStage("submitting_ocr");
                InternalJobStatusDto job = ocrClient.submitJob(nonHtmlPayloads, idempotencyKey);
                if (job == null || job.jobId() == null) {
                    throw new IllegalStateException("OCR service did not return a valid job ID");
                }
                session.setPythonJobId(job.jobId());
                log.info("session={} job={} event=job_dispatched docs={}",
                        session.getSessionId(), job.jobId(), nonHtmlPayloads.size());

                int pollFailures = 0;
                while (!session.isCancelled()) {
                    InternalJobStatusDto st;
                    try {
                        st = ocrClient.getJobStatus(job.jobId());
                        pollFailures = 0;
                    } catch (Exception pollEx) {
                        pollFailures++;
                        if (pollFailures > 5) {
                            throw pollEx;
                        }
                        Thread.sleep(1000);
                        continue;
                    }
                    if (st == null) {
                        throw new IllegalStateException("Lost OCR job status");
                    }
                    int pct = st.totalDocuments() > 0
                            ? 20 + (int) Math.round(60.0 * st.processedDocuments() / st.totalDocuments())
                            : 40;
                    session.setProgressPercent(Math.min(80, pct));
                    session.setProgressStage("ocr_" + st.status().toLowerCase());

                    if ("COMPLETED".equals(st.status())) {
                        break;
                    }
                    if ("FAILED".equals(st.status()) || "CANCELLED".equals(st.status())) {
                        session.setStatus("CANCELLED".equals(st.status()) ? ProcessingState.CANCELLED : ProcessingState.FAILED);
                        if (st.error() != null) session.getErrors().add(st.error());
                        return;
                    }
                    Thread.sleep(800);
                }

                if (session.isCancelled()) {
                    ocrClient.cancelJob(session.getPythonJobId());
                    session.setStatus(ProcessingState.CANCELLED);
                    session.setProgressStage("cancelled");
                    return;
                }

                InternalJobResultDto pyResult = ocrClient.getJobResult(session.getPythonJobId());
                if (pyResult == null) {
                    throw new IllegalStateException("Empty OCR result payload");
                }
                if (pyResult.documents() != null) {
                    mergedDocs.addAll(pyResult.documents());
                }
                if (pyResult.errors() != null) {
                    mergedErrors.addAll(pyResult.errors());
                }
            }

            session.setOcrDurationMs((System.nanoTime() - ocrStartNs) / 1_000_000L);
            session.setStatus(ProcessingState.OCR_COMPLETED);
            session.setProgressStage("mapping_fields");
            session.setProgressPercent(85);

            // Partition documents cleanly: keep GUARANTOR documents out of FIRM/PROPRIETOR mapping!
            List<InternalDocumentResultDto> firmDocs = new ArrayList<>();
            List<GuarantorDocInput> guarantorInputs = new ArrayList<>();
            Map<String, String> txtPreviewsByName = new LinkedHashMap<>();
            for (UploadPayload p : payloads) {
                String lower = p.filename() == null ? "" : p.filename().toLowerCase(Locale.ROOT);
                if (lower.endsWith(".txt")) {
                    txtPreviewsByName.put(p.filename(), new String(p.bytes(), java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            for (InternalDocumentResultDto d : mergedDocs) {
                UploadedDocument uDoc = session.getDocuments().stream()
                        .filter(u -> u.getOriginalFilename().equals(d.filename()))
                        .findFirst()
                        .orElse(null);
                boolean userAssignedGuarantor = uDoc != null && session.getDocumentGuarantorOverrides().containsKey(uDoc.getDocumentId());
                boolean fnIsGuarantor = guarantorFilenameClassifier != null && guarantorFilenameClassifier.classify(d.filename()).isGuarantorDocument();
                if (userAssignedGuarantor || fnIsGuarantor) {
                    String previewText = uDoc != null && uDoc.getSanitizedPreview() != null
                            ? uDoc.getSanitizedPreview()
                            : txtPreviewsByName.get(d.filename());
                    guarantorInputs.add(new GuarantorDocInput(d, uDoc, previewText));
                } else {
                    firmDocs.add(d);
                }
            }

            InternalJobResultDto result = new InternalJobResultDto(
                    session.getPythonJobId() != null ? session.getPythonJobId() : ("java-html-" + session.getSessionId()),
                    "COMPLETED",
                    firmDocs,
                    mergedErrors
            );
            log.info("session={} job={} event=ocr_result_received firmDocs={} guarantorDocs={}",
                    session.getSessionId(), result.jobId(), firmDocs.size(), guarantorInputs.size());
            if (!result.errors().isEmpty()) {
                session.getErrors().addAll(result.errors());
            }

            if (!firmDocs.isEmpty()) {
                fieldMappingService.mapResults(session, result);
                candidateMergeService.mergeAndDetectConflicts(session);
                if (factsProjectionService != null) {
                    factsProjectionService.projectDirectFieldsFromFacts(session);
                }
                session.setProgressStage("generating_summaries");
                session.setProgressPercent(90);
                if (summaryGenerationService != null) {
                    summaryGenerationService.generateAllSummaries(session);
                } else {
                    creditSummaryService.populateCreditSummaries(session);
                    backgroundSummaryService.populateBackgroundSummaries(session);
                }
                if (factsProjectionService != null) {
                    factsProjectionService.enforceSummaryConsistency(session);
                }
            }
            if (guarantorExtractionService != null) {
                session.setProgressStage("extracting_guarantors");
                session.setProgressPercent(95);
                guarantorExtractionService.extractAllGuarantors(session, guarantorInputs);
            }

            session.setProgressPercent(100);
            List<com.officeocr.entity.ExtractedField> allActiveFields = new ArrayList<>(session.getFields().values());
            for (int g = 1; g <= 3; g++) {
                var gVals = session.getGuarantorFields(g).values();
                boolean gActive = gVals.stream().anyMatch(f ->
                        (f.getValue() != null && !f.getValue().isBlank())
                        || !f.getCandidates().isEmpty()
                        || "CONFLICT_PENDING".equals(f.getStatus())
                        || "CONFIRMED".equals(f.getStatus())
                        || "APPROVED".equals(f.getStatus())
                );
                if (gActive) {
                    allActiveFields.addAll(gVals);
                }
            }
            boolean hasReviewIssues = !session.getConflicts().isEmpty()
                    || allActiveFields.stream().anyMatch(f ->
                            f.isEnabled() && (
                                    "CONFLICT_PENDING".equals(f.getStatus())
                                    || "AMBIGUOUS".equals(f.getStatus())
                                    || "INVALID".equals(f.getValidationStatus())
                                    || "INVALID".equals(f.getStatus())
                                    || "REVIEW_REQUIRED".equals(f.getStatus())
                                    || "STALE".equals(f.getStatus())
                                    || "DEFAULT".equals(f.getStatus())
                                    || "MISSING".equals(f.getStatus())
                                    || "MISSING_DATA".equals(f.getStatus())
                                    || "NEEDS_REVIEW".equals(f.getValidationStatus())
                                    || "CONFIRMATION_REQUIRED".equals(f.getEmployeeVerificationStatus())
                            ));
            if (hasReviewIssues) {
                session.setStatus(ProcessingState.REVIEW_REQUIRED);
                session.setProgressStage("review_required");
            } else {
                session.setStatus(ProcessingState.READY_FOR_EXPORT);
                session.setProgressStage("ready_for_export");
            }
            sessionService.save(session);
        } catch (Exception ex) {
            log.warn("session={} job={} event=processing_failed reason={}",
                    session.getSessionId(), session.getPythonJobId(), ex.getMessage());
            session.setStatus(ProcessingState.FAILED);
            session.setProgressStage("failed");
            session.getErrors().add(ex.getMessage());
        }
    }

    public void cancelProcessing(String sessionId, String token) {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        session.setCancelled(true);
        session.setStatus(ProcessingState.CANCELLED);
        session.setProgressStage("cancelled");
        if (session.getPythonJobId() != null) {
            try {
                ocrClient.cancelJob(session.getPythonJobId());
            } catch (Exception ignored) {}
        }
    }

    public RenderedPage renderDocumentPage(String sessionId, String token, String documentId, int pageNumber, Double scale) {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        UploadedDocument doc = session.getDocuments().stream()
                .filter(d -> documentId.equals(d.getDocumentId()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Document not found in session: " + documentId));
        byte[] fileBytes = storageService.readFile(sessionId, doc.getStoredFilename());
        return ocrClient.renderPage(doc.getOriginalFilename(), fileBytes, pageNumber, scale != null ? scale : 1.6);
    }

    public Map<String, Object> reextractField(
            String sessionId,
            String token,
            String fieldCode,
            String documentId,
            Integer pageNumber,
            List<Double> bbox
    ) {
        ProcessingSession session = sessionService.authorize(sessionId, token);
        if (registryService.isDisabled(fieldCode)) {
            throw new IllegalArgumentException("Cannot re-extract disabled field: " + fieldCode);
        }
        if (registryService.isDeferredSummary(fieldCode)) {
            throw new IllegalArgumentException("Cannot re-extract deferred summary field in Phase 5: " + fieldCode);
        }
        ExtractedField field = session.getFields().get(fieldCode);
        if (field == null) {
            throw new IllegalArgumentException("Unknown field code: " + fieldCode);
        }
        if (session.getDocuments().isEmpty()) {
            throw new IllegalArgumentException("No documents uploaded in session");
        }

        UploadedDocument targetDoc = resolveTargetDocument(session, field, fieldCode, documentId);
        byte[] fileBytes = storageService.readFile(sessionId, targetDoc.getStoredFilename());
        InternalReextractResultDto reextractRes = ocrClient.reextractField(
                targetDoc.getOriginalFilename(),
                fileBytes,
                fieldCode,
                pageNumber,
                bbox
        );

        int addedCount = 0;
        if (reextractRes != null && reextractRes.candidates() != null) {
            List<FieldCandidate> newCands = new ArrayList<>();
            for (SemanticCandidateDto sc : reextractRes.candidates()) {
                if (sc.value() == null || sc.value().isBlank()) continue;
                var outcome = validationService.validate(fieldCode, sc.value());
                List<String> warnings = new ArrayList<>(outcome.warnings());
                String effectiveStatus = outcome.status();
                if (sc.validationStatus() != null && ("INVALID".equals(sc.validationStatus()) || "REVIEW_REQUIRED".equals(sc.validationStatus()))) {
                    effectiveStatus = sc.validationStatus();
                }
                String docType = sc.documentType() != null ? sc.documentType() : targetDoc.getDocumentType();
                SourceEvidence ev = new SourceEvidence(
                        targetDoc.getDocumentId(),
                        targetDoc.getOriginalFilename(),
                        sc.pageNumber() != null ? sc.pageNumber() : reextractRes.pageNumber(),
                        sc.evidence(),
                        sc.extractionMethod() != null ? sc.extractionMethod() : "TARGETED_REEXTRACT",
                        sc.ocrConfidence(),
                        sc.boundingBox(),
                        docType,
                        sc.sourceLabel(),
                        sc.sourceTable(),
                        sc.identityMatchStatus(),
                        sc.pageWidth(),
                        sc.pageHeight(),
                        sc.templateId(),
                        sc.cardType(),
                        sc.ocrEngine()
                );
                int priority = sourcePriorityEngine.priorityOf(fieldCode, docType);
                FieldCandidate cand = new FieldCandidate(
                        UUID.randomUUID().toString(),
                        fieldCode,
                        sc.semanticField(),
                        sc.entityType(),
                        sc.rawValue(),
                        outcome.normalizedValue(),
                        ev,
                        effectiveStatus,
                        warnings
                );
                double conf = confidenceCalculator.computeConfidence(
                        cand,
                        priority,
                        "MATCHED".equalsIgnoreCase(sc.identityMatchStatus()),
                        !"INVALID".equals(effectiveStatus)
                );
                cand.setSourcePriority(priority);
                cand.setConfidenceScore(conf);
                cand.setMatchedEntity(sc.entityType());
                cand.setValidationReason(warnings.isEmpty()
                        ? "Targeted re-extraction from " + targetDoc.getOriginalFilename()
                        : String.join("; ", warnings));
                newCands.add(cand);
            }

            if (!newCands.isEmpty()) {
                for (FieldCandidate nc : newCands) {
                    boolean duplicate = field.getCandidates().stream().anyMatch(existing ->
                            existing.getNormalizedValue() != null
                                    && existing.getNormalizedValue().equalsIgnoreCase(nc.getNormalizedValue())
                                    && existing.getEvidence() != null && nc.getEvidence() != null
                                    && java.util.Objects.equals(existing.getEvidence().documentName(), nc.getEvidence().documentName())
                                    && java.util.Objects.equals(existing.getEvidence().pageNumber(), nc.getEvidence().pageNumber()));
                    if (!duplicate) {
                        field.getCandidates().add(0, nc);
                        addedCount++;
                    }
                }
                FieldCandidate top = newCands.get(0);
                if (!"INVALID".equals(top.getValidationStatus()) && !"REVIEW_REQUIRED".equals(top.getValidationStatus())) {
                    field.setValue(top.getNormalizedValue());
                    field.setStatus(registryService.isCalculated(fieldCode) ? "CALCULATED" : "EXTRACTED");
                    field.setValidationStatus("VALIDATED");
                    field.setEmployeeVerificationStatus("PENDING_REVIEW");
                    field.setConfidenceScore(top.getConfidenceScore());
                    field.setSourceDocument(targetDoc.getOriginalFilename());
                    field.setValidationReason(top.getValidationReason());
                    field.setWarnings(top.getWarnings());
                } else {
                    field.setValidationStatus("INVALID".equals(top.getValidationStatus()) ? "INVALID" : "NEEDS_REVIEW");
                    field.setWarnings(top.getWarnings());
                    field.setValidationReason(top.getValidationReason());
                }

                if ("FRADD'".equals(fieldCode) && session.isFactoryAddressFollowsRegistered()) {
                    candidateMergeService.syncFactoryFromRegisteredAddress(session);
                } else if ("PROPDOB'".equals(fieldCode) && field.getValue() != null) {
                    LocalDate refDate = session.getAgeReferenceDate() != null
                            ? session.getAgeReferenceDate()
                            : LocalDate.now(FieldValidationService.INDIA_ZONE);
                    var detailed = validationService.calculateDetailedAge(field.getValue(), refDate);
                    ExtractedField ageField = session.getFields().get("PROPAGE'");
                    if (detailed != null && ageField != null && ageField.isEnabled()) {
                        session.setAgeMonths(detailed.months());
                        session.setAgeDays(detailed.days());
                        ageField.setValue(String.valueOf(detailed.years()));
                        ageField.setStatus("CALCULATED");
                        ageField.setValidationStatus("VALIDATED");
                    }
                } else if ("FGST'".equals(fieldCode) || "FPAN'".equals(fieldCode) || "PROPPAN'".equals(fieldCode)) {
                    crossDocService.verifyPanGstinConsistency(session);
                }
                if (summaryGenerationService != null) {
                    summaryGenerationService.onUpstreamFieldChanged(session, fieldCode);
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", sessionId);
        out.put("field_code", fieldCode);
        out.put("document_id", targetDoc.getDocumentId());
        out.put("document_name", targetDoc.getOriginalFilename());
        out.put("candidates_added", addedCount);
        out.put("reused_cache", reextractRes != null && Boolean.TRUE.equals(reextractRes.reusedCache()));
        out.put("duration_ms", reextractRes != null ? reextractRes.durationMs() : 0.0);
        out.put("warnings", reextractRes != null && reextractRes.warnings() != null ? reextractRes.warnings() : List.of());
        out.put("field", field);
        return out;
    }

    private UploadedDocument resolveTargetDocument(
            ProcessingSession session,
            ExtractedField field,
            String fieldCode,
            String requestedDocId
    ) {
        if (requestedDocId != null && !requestedDocId.isBlank()) {
            return session.getDocuments().stream()
                    .filter(d -> requestedDocId.equals(d.getDocumentId()))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Document not found in session: " + requestedDocId));
        }
        if (!field.getCandidates().isEmpty() && field.getCandidates().get(0).getEvidence() != null) {
            SourceEvidence ev = field.getCandidates().get(0).getEvidence();
            if (ev.documentId() != null) {
                var byId = session.getDocuments().stream()
                        .filter(d -> ev.documentId().equals(d.getDocumentId()))
                        .findFirst();
                if (byId.isPresent()) return byId.get();
            }
            if (ev.documentName() != null) {
                var byName = session.getDocuments().stream()
                        .filter(d -> ev.documentName().equalsIgnoreCase(d.getOriginalFilename()))
                        .findFirst();
                if (byName.isPresent()) return byName.get();
            }
        }
        String upper = fieldCode.toUpperCase(Locale.ROOT);
        String preferredType = null;
        if (upper.startsWith("FGST") || "FRADD'".equals(upper) || "FFADD'".equals(upper)) preferredType = "GST_CERTIFICATE";
        else if (upper.startsWith("FUDYAM") || "FACTIVITY'".equals(upper)) preferredType = "UDYAM_CERTIFICATE";
        else if (upper.startsWith("PROP")) preferredType = upper.contains("ADD") || upper.contains("ADHAR") ? "AADHAAR_CARD" : "PAN_CARD";
        else if ("FCCIBIL'".equals(upper) || "FCDATE'".equals(upper)) preferredType = "COMMERCIAL_CIBIL";
        else if ("FCRIF'".equals(upper) || "FCRIFDATE'".equals(upper)) preferredType = "COMMERCIAL_CRIF";
        else if ("PCIBIL'".equals(upper) || "PCIBILDATE'".equals(upper)) preferredType = "PERSONAL_CIBIL";
        else if ("PCRIF'".equals(upper) || "PCRIFDATE'".equals(upper)) preferredType = "PERSONAL_CRIF";

        if (preferredType != null) {
            String pref = preferredType;
            var match = session.getDocuments().stream()
                    .filter(d -> d.getDocumentType() != null && (pref.equals(d.getDocumentType())
                            || (pref.equals("PAN_CARD") || pref.equals("AADHAAR_CARD")) && "COMBINED_PAN_AADHAAR".equals(d.getDocumentType())))
                    .findFirst();
            if (match.isPresent()) return match.get();
        }
        return session.getDocuments().get(0);
    }
}

