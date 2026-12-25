package com.officeocr.extraction;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.InternalJobResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.extraction.FirmIdentityService.FirmIdentity;
import com.officeocr.extraction.ProprietorIdentityService.IdentityMatchResult;
import com.officeocr.extraction.ProprietorIdentityService.MatchStatus;
import com.officeocr.extraction.ProprietorIdentityService.ProprietorIdentity;
import com.officeocr.service.FieldRegistryService;
import com.officeocr.validation.FieldConfidenceCalculator;
import com.officeocr.validation.FieldValidationService;
import com.officeocr.validation.FieldValidationService.DetailedAge;
import com.officeocr.validation.SourcePriorityEngine;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FieldMappingService {

    private static final DateTimeFormatter OUTPUT_DATE_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    private static final Map<String, String> SEMANTIC_TO_FIELD = Map.ofEntries(
            Map.entry("FIRM_NAME", "FNAME'"),
            Map.entry("FIRM_MOBILE", "FMOBNO'"),
            Map.entry("FIRM_EMAIL", "FEMAILID'"),
            Map.entry("FIRM_REG_ADDRESS", "FRADD'"),
            Map.entry("FIRM_FACTORY_ADDRESS", "FFADD'"),
            Map.entry("FIRM_ACTIVITY", "FACTIVITY'"),
            Map.entry("FIRM_GSTIN", "FGST'"),
            Map.entry("FIRM_GST_DATE", "FGSTDATE'"),
            Map.entry("FIRM_PAN", "FPAN'"),
            Map.entry("FIRM_UDYAM", "FUDYAM'"),
            Map.entry("FIRM_UDYAM_DATE", "FUDYAMDATE'"),
            Map.entry("COMM_CIBIL_RANK", "FCCIBIL'"),
            Map.entry("COMM_CIBIL_DATE", "FCDATE'"),
            Map.entry("COMM_CRIF_SCORE", "FCRIF'"),
            Map.entry("COMM_CRIF_DATE", "FCRIFDATE'"),
            Map.entry("PROP_QUALIFICATION", "PROPQUALIFICATION'"),
            Map.entry("PROP_NAME", "PROPNAME'"),
            Map.entry("PROP_FATHER_NAME", "PROPFANAME'"),
            Map.entry("PROP_ADDRESS", "PROPADD'"),
            Map.entry("PROP_PAN", "PROPPAN'"),
            Map.entry("PROP_DOB", "PROPDOB'"),
            Map.entry("PROP_AADHAAR", "PROPADHAR'"),
            Map.entry("PERS_CIBIL_SCORE", "PCIBIL'"),
            Map.entry("PERS_CIBIL_DATE", "PCIBILDATE'"),
            Map.entry("PERS_CRIF_SCORE", "PCRIF'"),
            Map.entry("PERS_CRIF_DATE", "PCRIFDATE'")
    );

    private final FieldRegistryService registryService;
    private final FieldValidationService validationService;
    private final ProprietorIdentityService identityService;
    private final FirmIdentityService firmIdentityService;
    private final SourcePriorityEngine sourcePriorityEngine;
    private final FieldConfidenceCalculator confidenceCalculator;
    private final String defaultPcrifPolicy;
    private final boolean defaultPcrifPolicyConfirmed;
    private final boolean factoryAddressFollowsRegistered;

    @Autowired
    public FieldMappingService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            ProprietorIdentityService identityService,
            FirmIdentityService firmIdentityService,
            SourcePriorityEngine sourcePriorityEngine,
            FieldConfidenceCalculator confidenceCalculator,
            @Value("${officeocr.pcrif-source-policy:PERSONAL_CRIF}") String defaultPcrifPolicy,
            @Value("${officeocr.pcrif-policy-confirmed:false}") boolean defaultPcrifPolicyConfirmed,
            @Value("${officeocr.validation.factory-address-follows-registered:false}") boolean factoryAddressFollowsRegistered
    ) {
        this.registryService = registryService;
        this.validationService = validationService;
        this.identityService = identityService;
        this.firmIdentityService = firmIdentityService;
        this.sourcePriorityEngine = sourcePriorityEngine;
        this.confidenceCalculator = confidenceCalculator;
        this.defaultPcrifPolicy = defaultPcrifPolicy;
        this.defaultPcrifPolicyConfirmed = defaultPcrifPolicyConfirmed;
        this.factoryAddressFollowsRegistered = factoryAddressFollowsRegistered;
    }

    public FieldMappingService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            ProprietorIdentityService identityService,
            FirmIdentityService firmIdentityService,
            String defaultPcrifPolicy,
            boolean defaultPcrifPolicyConfirmed
    ) {
        this(
                registryService,
                validationService,
                identityService,
                firmIdentityService,
                new SourcePriorityEngine(),
                new FieldConfidenceCalculator(),
                defaultPcrifPolicy,
                defaultPcrifPolicyConfirmed,
                false
        );
    }

    public FieldMappingService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            ProprietorIdentityService identityService,
            FirmIdentityService firmIdentityService
    ) {
        this(registryService, validationService, identityService, firmIdentityService, new SourcePriorityEngine(), new FieldConfidenceCalculator(), "PERSONAL_CRIF", false, false);
    }

    public FieldMappingService(
            FieldRegistryService registryService,
            FieldValidationService validationService,
            ProprietorIdentityService identityService
    ) {
        this(registryService, validationService, identityService, new FirmIdentityService(new FieldNormalizationService()), new SourcePriorityEngine(), new FieldConfidenceCalculator(), "PERSONAL_CRIF", false, false);
    }

    public void mapResults(ProcessingSession session, InternalJobResultDto ocrResult) {
        if (ocrResult == null || ocrResult.documents() == null || ocrResult.documents().isEmpty()) return;
        long validationStartNs = System.nanoTime();
        session.setLastOcrResult(ocrResult);
        session.setFactoryAddressFollowsRegistered(true);
        var previousCredit = new ArrayList<FieldCandidate>();
        for (String code : List.of("PCIBIL'", "PCIBILDATE'", "PCRIFDATE'")) {
            var field=session.getFields().get(code);
            if (field!=null) field.getCandidates().stream()
                .filter(c -> "VALID".equals(c.getValidationStatus()) && c.getEvidence()!=null
                       && c.getNormalizedValue()!=null && !c.getNormalizedValue().isBlank())
                .forEach(previousCredit::add);
        }
        session.getCreditReportFacts().clear();
        session.getBackgroundFacts().clear();
        session.getSummaryMetadata().clear();
        session.setOriginalPersonalCibilDate(null);
        session.setOriginalPersonalCrifDate(null);
        session.setOriginalCommercialCrifScore(null);
        session.setOriginalPersonalCrifScore(null);
        if (session.getPcrifSourcePolicy() == null || session.getPcrifSourcePolicy().isBlank()) {
            session.setPcrifSourcePolicy(defaultPcrifPolicy);
            session.setPcrifPolicyConfirmed(defaultPcrifPolicyConfirmed);
        }

        for (ExtractedField ef : session.getFields().values()) {
            if (ef.employeeApproved()) continue;
            ef.getCandidates().clear();
            ef.getWarnings().clear();
            ef.setSourceDocument(null);
            ef.setValue(null);
            ef.setValidationReason(null);
            ef.setConfidenceScore(null);
            ef.setMatchedEntity(null);
            if (!ef.isEnabled() || registryService.isDisabled(ef.getFieldCode())) {
                ef.setStatus("DISABLED");
                ef.setValidationStatus("NOT_APPLICABLE");
                ef.setEmployeeVerificationStatus("NOT_APPLICABLE");
            } else if (registryService.isDeferredSummary(ef.getFieldCode())) {
                ef.setStatus("DEFERRED_SUMMARY");
                ef.setValidationStatus("NOT_APPLICABLE");
                ef.setEmployeeVerificationStatus("NOT_APPLICABLE");
            } else {
                ef.setStatus("MISSING");
                ef.setValidationStatus("MISSING");
                ef.setEmployeeVerificationStatus("PENDING_REVIEW");
            }
        }



        // Step 1: Resolve FirmIdentity + ProprietorIdentity across uploaded docs before personal credit mapping
        FirmIdentity firmIdentity = firmIdentityService.resolveFromDocuments(ocrResult);
        ProprietorIdentity propIdentity = identityService.resolveFromDocuments(ocrResult, firmIdentity);
        session.setFirmNameResolved(firmIdentity.firmName());
        session.setProprietorNameResolved(propIdentity.fullName());
        session.setProprietorFatherNameResolved(propIdentity.fatherName());
        session.setProprietorPanResolved(propIdentity.pan());
        session.setProprietorDobResolved(propIdentity.dob() != null ? propIdentity.dob().format(OUTPUT_DATE_FMT) : null);
        session.setFirmIdentityVerified(firmIdentity.firmName() != null
                && (firmIdentity.gstin() != null || firmIdentity.firmPan() != null || firmIdentity.udyamNumber() != null));
        session.setProprietorIdentityVerified(propIdentity.fullName() != null && propIdentity.pan() != null);
        session.setAgeMonths(null);
        session.setAgeDays(null);
        List<String> separateFactoryWarnings = new ArrayList<>();
        if (!propIdentity.aadhaarMatchesPan() && propIdentity.aadhaarMismatchReason() != null) {
            session.getErrors().add("Withheld mismatched Aadhaar identity: " + propIdentity.aadhaarMismatchReason());
        }

        List<FieldCandidate> personalCibilDateCands = new ArrayList<>();
        List<FieldCandidate> personalCrifDateCands = new ArrayList<>();

        // Strict Section 4 execution dependency order:
        // GST -> UDYAM -> PAN -> AADHAAR/COMBINED -> COMMERCIAL_CIBIL -> COMMERCIAL_CRIF -> PERSONAL_CIBIL -> PERSONAL_CRIF -> OTHER
        List<InternalDocumentResultDto> orderedDocs = new ArrayList<>(ocrResult.documents());
        orderedDocs.sort(Comparator.comparingInt(d -> executionOrder(d.documentType())));

        // For sole proprietorships the GST registration embeds an individual PAN.
        // Use it for personal credit report matching, NEVER putting FIRM_NAME into creditOwner.fullName()!
        var creditOwner = propIdentity;
        String firmPan = firmIdentity.firmPan();
        if (propIdentity.pan() == null && firmPan != null && firmPan.matches("[A-Z]{3}P[A-Z][0-9]{4}[A-Z]")) {
            creditOwner = new ProprietorIdentity(
                    propIdentity.fullName(),
                    firmPan, propIdentity.dob(), null, null, List.of());
        }
        var matchedReports=new java.util.HashSet<String>();
        var eligibleReports=new java.util.HashSet<String>();
        for (InternalDocumentResultDto doc : orderedDocs) {
            session.getDocuments().stream()
                    .filter(d -> d.getOriginalFilename().equals(doc.filename()))
                    .findFirst()
                    .ifPresent(u -> {
                        u.setDocumentType(doc.documentType());
                        u.setPageCount(doc.totalPages());
                        if (u.getExtractionMethod() == null || u.getExtractionMethod().isBlank()) {
                            u.setExtractionMethod(doc.ocrEngine());
                        }
                        u.setStatus(doc.failedPages() > 0 && doc.processedPages() == 0 ? "FAILED" : "OCR_COMPLETED");
                    });

            if (doc.creditReportFacts() != null) {
                session.getCreditReportFacts().addAll(doc.creditReportFacts());
            }
            if (doc.backgroundFacts() != null) {
                session.getBackgroundFacts().addAll(doc.backgroundFacts());
            }
            if (doc.candidates() == null) {
                continue;
            }

            // Personal credit identity check for this document
            IdentityMatchResult docPersonalMatch = new IdentityMatchResult(MatchStatus.UNVERIFIED, "N/A");
            if (doc.documentType() != null && doc.documentType().startsWith("PERSONAL_")) {
                CreditReportFactsDto docFacts = doc.creditReportFacts() != null && !doc.creditReportFacts().isEmpty()
                        ? doc.creditReportFacts().get(0) : null;
                docPersonalMatch = identityService.verifyPersonalCreditReport(propIdentity, doc, docFacts);
                if (docPersonalMatch.status() == MatchStatus.MISMATCH) {
                    session.getErrors().add("Rejected personal credit report (" + doc.filename() + "): " + docPersonalMatch.reason());
                }
            }

            var creditMatch=docPersonalMatch;
            if (("PERSONAL_CIBIL".equals(doc.documentType()) || "PERSONAL_CRIF".equals(doc.documentType())) && creditOwner!=propIdentity) {
                var facts=doc.creditReportFacts()==null?null:doc.creditReportFacts().stream()
                        .filter(f -> "PERSONAL".equals(f.reportScope())).findFirst().orElse(null);
                creditMatch=identityService.verifyPersonalCreditReport(creditOwner,doc,facts);
            }
            if ("PERSONAL_CIBIL".equals(doc.documentType()) || "PERSONAL_CRIF".equals(doc.documentType())) {
                if (creditMatch.status()==MatchStatus.MATCHED) matchedReports.add(doc.documentId());
                if (creditMatch.status()==MatchStatus.MATCHED || creditMatch.status()==MatchStatus.UNVERIFIED)
                    eligibleReports.add(doc.documentId());
            }
            for (SemanticCandidateDto sc : doc.candidates()) {
                String semantic = sc.semanticField();
                if (semantic==null || sc.value()==null || sc.value().isBlank()) continue;
                String key = FieldRegistryService.canonicalKey(semantic);
                semantic = SEMANTIC_TO_FIELD.containsKey(key) ? key : SEMANTIC_TO_FIELD.entrySet().stream()
                        .filter(entry -> FieldRegistryService.canonicalKey(entry.getValue()).equals(key))
                        .map(java.util.Map.Entry::getKey).findFirst().orElse(key);
                if ("MISSING".equalsIgnoreCase(sc.value().trim())) continue;
                if (creditMatch.status() == MatchStatus.MISMATCH) {
                    // Reject all proprietor/bureau fields from a mismatched non-proprietor personal report
                    continue;
                }
                String effectiveDocType = sc.documentType() != null ? sc.documentType() : doc.documentType();

                // Commercial vs Personal strict scope guard
                String targetCode = SEMANTIC_TO_FIELD.get(semantic);
                if (targetCode == null || registryService.isDisabled(targetCode) || registryService.isDeferredSummary(targetCode)) {
                    continue;
                }
                if (!isScopeCompatible(targetCode, effectiveDocType)) {
                    continue;
                }
                // Strict document-level & candidate-level PAN-only gate for PROPNAME' and PROPFANAME':
                // CIBIL, CRIF, Aadhaar-only, GST, Udyam, and generic fallback documents are unconditionally forbidden.
                if (isProprietorPanIdentityField(targetCode)) {
                    String topDocType = doc.documentType() == null ? "" : doc.documentType().toUpperCase(Locale.ROOT);
                    if (!("PAN_CARD".equals(topDocType) || "COMBINED_PAN_AADHAAR".equals(topDocType))) {
                        continue;
                    }
                    if (!isVerifiedProprietorPanCandidate(targetCode, doc, sc, effectiveDocType, propIdentity, firmIdentity)) {
                        continue;
                    }
                }
                if ((effectiveDocType != null && (effectiveDocType.startsWith("PERSONAL_") || effectiveDocType.startsWith("COMMERCIAL_")))) {
                    if ("PROPPAN'".equals(targetCode) && propIdentity.pan() != null) {
                        continue;
                    }
                }

                // Enforce proprietor identity verification on Personal CIBIL / CRIF score and date
                boolean isPersonalBureauField = targetCode.startsWith("PCIBIL") || targetCode.startsWith("PCRIF");
                String idMatchStr = sc.identityMatchStatus();
                if (isPersonalBureauField) {
                    String required=targetCode.startsWith("PCIBIL")?"PERSONAL_CIBIL":"PERSONAL_CRIF";
                    if (!required.equals(effectiveDocType) || !required.equals(doc.documentType())
                            || !eligibleReports.contains(doc.documentId())) continue;
                    if (creditMatch.status() == MatchStatus.MISMATCH || creditMatch.status() == MatchStatus.COMMERCIAL_SCOPE) {
                        continue;
                    }
                    idMatchStr = creditMatch.status().name();
                }

                // Never allow residential Aadhaar address into FRADD' or FFADD'
                if (("FRADD'".equals(targetCode) || "FFADD'".equals(targetCode)) && "AADHAAR_CARD".equals(effectiveDocType)) {
                    continue;
                }
                // Rule 6: FFADD' = FRADD' (derived strictly from finalized FRADD' when enabled; capture distinct factory evidence as warning)
                if ("FFADD'".equals(targetCode)) continue;
                // Cross-card identity guard: never merge mismatched Aadhaar card into PAN proprietor fields
                if (!propIdentity.aadhaarMatchesPan() && "AADHAAR_CARD".equals(effectiveDocType)
                        && ("PROPNAME'".equals(targetCode) || "PROPFANAME'".equals(targetCode)
                        || "PROPADHAR'".equals(targetCode) || "PROPADD'".equals(targetCode))) {
                    continue;
                }

                var outcome = validationService.validate(targetCode, sc.value());
                List<String> candidateWarnings = new ArrayList<>(outcome.warnings());
                String effectiveStatus = outcome.status();
                if (sc.validationStatus() != null && ("INVALID".equals(sc.validationStatus()) || "REVIEW_REQUIRED".equals(sc.validationStatus()))) {
                    effectiveStatus = sc.validationStatus();
                }

                SourceEvidence evidence = new SourceEvidence(
                        doc.documentId(),
                        doc.filename(),
                        sc.pageNumber(),
                        sc.evidence(),
                        sc.extractionMethod(),
                        sc.ocrConfidence(),
                        sc.boundingBox(),
                        effectiveDocType,
                        sc.sourceLabel(),
                        sc.sourceTable(),
                        idMatchStr,
                        sc.pageWidth(),
                        sc.pageHeight(),
                        sc.templateId(),
                        sc.cardType(),
                        sc.ocrEngine() != null ? sc.ocrEngine() : doc.ocrEngine(),
                        sc.documentHash(),
                        sc.sectionHeading(),
                        sc.domPath(),
                        sc.tableIndex(),
                        sc.rowIndex(),
                        sc.columnIndex()
                );

                int sourcePriority = sourcePriorityEngine.priorityOf(targetCode, effectiveDocType);
                boolean idVerified = "MATCHED".equalsIgnoreCase(idMatchStr)
                        || ("FIRM".equalsIgnoreCase(sc.entityType()) && session.isFirmIdentityVerified())
                        || ("PROPRIETOR".equalsIgnoreCase(sc.entityType()) && isKycSource(effectiveDocType) && propIdentity.pan() != null);
                FieldCandidate candidate = new FieldCandidate(
                        UUID.randomUUID().toString(),
                        targetCode,
                        semantic,
                        sc.entityType(),
                        sc.rawValue(),
                        outcome.normalizedValue(),
                        evidence,
                        effectiveStatus,
                        candidateWarnings
                );
                boolean formatValid = !"INVALID".equals(effectiveStatus);
                double conf = confidenceCalculator.computeConfidence(candidate, sourcePriority, idVerified, formatValid);
                if (formatValid && sc.ocrConfidence() != null && !confidenceCalculator.meetsMinimumThreshold(conf)
                        && !"CALCULATED_VALUE".equals(sc.extractionMethod()) && !"USER_CONFIGURED_DEFAULT".equals(sc.extractionMethod())) {
                    effectiveStatus = "REVIEW_REQUIRED";
                    candidate.setValidationStatus(effectiveStatus);
                    candidateWarnings.add("Confidence " + conf + " is below threshold " + confidenceCalculator.getMinConfidenceThreshold());
                    candidate.setWarnings(candidateWarnings);
                }
                candidate.setSourcePriority(sourcePriority);
                candidate.setConfidenceScore(conf);
                candidate.setMatchedEntity("FIRM".equalsIgnoreCase(sc.entityType())
                        ? firmIdentity.firmName()
                        : ("PROPRIETOR".equalsIgnoreCase(sc.entityType()) ? propIdentity.fullName() : sc.entityType()));
                candidate.setValidationReason(!candidateWarnings.isEmpty()
                        ? String.join("; ", candidateWarnings)
                        : ("VALID".equals(effectiveStatus) ? "Passed format, source priority (" + sourcePriority + "), and entity checks"
                                : "Flagged for employee review (" + effectiveStatus + ")"));

                if ("PCIBILDATE'".equals(targetCode)) {
                    personalCibilDateCands.add(candidate);
                    continue;
                }
                if ("PCRIFDATE'".equals(targetCode)) {
                    personalCrifDateCands.add(candidate);
                    continue;
                }

                if ("FCRIF'".equals(targetCode) && "VALID".equals(effectiveStatus)) {
                    session.setOriginalCommercialCrifScore(candidate.getNormalizedValue());
                }
                if ("PCRIF'".equals(targetCode) && "VALID".equals(effectiveStatus)) {
                    session.setOriginalPersonalCrifScore(candidate.getNormalizedValue());
                    if ("COMMERCIAL_CRIF".equalsIgnoreCase(session.getPcrifSourcePolicy()) && session.isPcrifPolicyConfirmed()) {
                        // Store original personal CRIF score internally, but do not populate PCRIF' when COMMERCIAL_CRIF policy is active
                        continue;
                    }
                }

                ExtractedField targetField = session.getFields().get(targetCode);
                if (targetField != null && targetField.isEnabled()) {
                    targetField.getCandidates().add(candidate);
                }
            }
        }

        // Apply confirmed COMMERCIAL_CRIF -> PCRIF' policy if active
        if ("COMMERCIAL_CRIF".equalsIgnoreCase(session.getPcrifSourcePolicy()) && session.isPcrifPolicyConfirmed()) {
            ExtractedField fcrif = session.getFields().get("FCRIF'");
            ExtractedField pcrif = session.getFields().get("PCRIF'");
            if (fcrif != null && !fcrif.getCandidates().isEmpty() && pcrif != null && pcrif.isEnabled()) {
                pcrif.getCandidates().clear();
                FieldCandidate src = fcrif.getCandidates().get(0);
                SourceEvidence ev = src.getEvidence();
                SourceEvidence policyEv = new SourceEvidence(
                        ev != null ? ev.documentId() : "policy-commercial-crif",
                        ev != null ? ev.documentName() : "Commercial CRIF Report",
                        ev != null ? ev.pageNumber() : null,
                        "Derived from verified firm CRIF HM Score under confirmed COMMERCIAL_CRIF policy",
                        "DERIVED_FROM_COMMERCIAL_CRIF_POLICY",
                        ev != null ? ev.ocrConfidence() : null,
                        null,
                        ev != null ? ev.documentType() : null,
                        "CRIF HM Score (Commercial Policy)",
                        null,
                        "MATCHED",
                        null,
                        null,
                        ev != null ? ev.templateId() : null,
                        ev != null ? ev.cardType() : null,
                        ev != null ? ev.ocrEngine() : null
                );
                FieldCandidate policyCand = new FieldCandidate(
                        UUID.randomUUID().toString(),
                        "PCRIF'",
                        "COMM_CRIF_SCORE",
                        "FIRM",
                        src.getOriginalValue(),
                        src.getNormalizedValue(),
                        policyEv,
                        src.getValidationStatus(),
                        List.of("Populated from firm CRIF HM Score per confirmed COMMERCIAL_CRIF policy")
                );
                policyCand.setSourcePriority(100);
                policyCand.setConfidenceScore(src.getConfidenceScore() != null ? src.getConfidenceScore() : 0.90);
                policyCand.setMatchedEntity(firmIdentity.firmName());
                policyCand.setValidationReason("Derived from verified commercial CRIF score under confirmed COMMERCIAL_CRIF policy");
                pcrif.getCandidates().add(policyCand);
            }
        }

        // Prioritize PAN Card on PROPFANAME' (Father's Name) and never allow copying PROPNAME' into PROPFANAME'
        prioritizePanOnPropFatherName(session);
        // Prioritize NIC-5 entries on FACTIVITY' over NIC-2/4 generic descriptions
        prioritizeNic5OnActivity(session);
        if (!separateFactoryWarnings.isEmpty()) {
            ExtractedField ffaddField = session.getFields().get("FFADD'");
            if (ffaddField != null) {
                for (String w : separateFactoryWarnings) {
                    if (!ffaddField.getWarnings().contains(w)) {
                        ffaddField.getWarnings().add(w);
                    }
                }
            }
        }

        // Strict document isolation: PCIBILDATE' comes ONLY from PERSONAL_CIBIL and PCRIFDATE' comes ONLY from PERSONAL_CRIF


        for (String code : List.of("PCIBIL'", "PCIBILDATE'", "PCRIFDATE'")) {
            var field=session.getFields().get(code);
            if (field==null || !field.isEnabled()) continue;
            var candidates=field.getCandidates();
            if ("PCIBILDATE'".equals(code)) candidates.addAll(personalCibilDateCands);
            if ("PCRIFDATE'".equals(code)) candidates.addAll(personalCrifDateCands);
            if (candidates.isEmpty()) previousCredit.stream()
                    .filter(c -> code.equals(c.getFieldCode()) && eligibleReports.contains(c.getEvidence().documentId())
                            && orderedDocs.stream().anyMatch(d -> java.util.Objects.equals(d.documentId(),c.getEvidence().documentId())
                                    && java.util.Objects.equals(d.filename(),c.getEvidence().documentName())
                                    && java.util.Objects.equals(d.documentType(),c.getEvidence().documentType())))
                    .forEach(candidates::add);
            if(candidates.stream().anyMatch(c -> matchedReports.contains(c.getEvidence().documentId())))
                candidates.removeIf(c -> !matchedReports.contains(c.getEvidence().documentId()));
            if(candidates.stream().anyMatch(c -> "VALID".equals(c.getValidationStatus())))
                candidates.removeIf(c -> "INVALID".equals(c.getValidationStatus()));
            var distinct=candidates.stream().filter(c -> "VALID".equals(c.getValidationStatus()))
                    .map(FieldCandidate::getNormalizedValue).distinct().toList();
            if (distinct.size()==1) {
                if ("PCIBILDATE'".equals(code)) session.setOriginalPersonalCibilDate(distinct.get(0));
                if ("PCRIFDATE'".equals(code)) session.setOriginalPersonalCrifDate(distinct.get(0));
            }
        }

        if (session.getProprietorNameResolved() != null || session.getProprietorPanResolved() != null) applyFixedQualificationDefault(session);

        // Calculate PROPAGE' using LocalDate (Asia/Kolkata) & Period ONLY when PROPDOB' is valid and non-conflicting
        LocalDate refDate = session.getReviewDate() != null ? session.getReviewDate() : LocalDate.now(FieldValidationService.INDIA_ZONE);
        session.setAgeReferenceDate(refDate);
        ExtractedField dobField = session.getFields().get("PROPDOB'");
        ExtractedField ageField = session.getFields().get("PROPAGE'");
        if (dobField != null && !dobField.getCandidates().isEmpty() && ageField != null && ageField.isEnabled()) {
            List<String> validDobs = dobField.getCandidates().stream()
                    .filter(c -> "VALID".equals(c.getValidationStatus()))
                    .map(FieldCandidate::getNormalizedValue)
                    .distinct()
                    .toList();
            if (validDobs.size() == 1) {
                FieldCandidate verifiedDob = dobField.getCandidates().stream()
                        .filter(c -> "VALID".equals(c.getValidationStatus()))
                        .findFirst().orElseThrow();
                DetailedAge detailed = validationService.calculateDetailedAge(verifiedDob.getNormalizedValue(), refDate);
                if (detailed != null) {
                    session.setAgeMonths(detailed.months());
                    session.setAgeDays(detailed.days());
                    FieldCandidate ageCand = new FieldCandidate(
                            UUID.randomUUID().toString(),
                            "PROPAGE'",
                            "PROP_AGE",
                            "PROPRIETOR",
                            String.valueOf(detailed.years()),
                            String.valueOf(detailed.years()),
                            new SourceEvidence(
                                    verifiedDob.getEvidence().documentId(),
                                    verifiedDob.getEvidence().documentName(),
                                    verifiedDob.getEvidence().pageNumber(),
                                    "Calculated from verified DOB " + verifiedDob.getNormalizedValue() + " as of " + refDate.format(OUTPUT_DATE_FMT),
                                    "CALCULATED_VALUE",
                                    null,
                                    null,
                                    verifiedDob.getEvidence().documentType(),
                                    "Date of Birth",
                                    null,
                                    "MATCHED",
                                    null,
                                    null
                            ),
                            "VALID",
                            List.of()
                    );
                    ageCand.setSourcePriority(100);
                    ageCand.setConfidenceScore(verifiedDob.getConfidenceScore() != null ? verifiedDob.getConfidenceScore() : 0.95);
                    ageCand.setMatchedEntity(propIdentity.fullName());
                    ageCand.setValidationReason("Calculated via Period.between(PROPDOB', Asia/Kolkata)");
                    ageField.getCandidates().add(ageCand);
                }
            }
        }
        session.setValidationDurationMs((System.nanoTime() - validationStartNs) / 1_000_000L);
    }

    private void applyFixedQualificationDefault(ProcessingSession session) {
        ExtractedField qualField = session.getFields().get("PROPQUALIFICATION'");
        if (qualField == null || !qualField.isEnabled() || qualField.employeeApproved() || !qualField.getCandidates().isEmpty()) return;
        FieldCandidate qualCand = new FieldCandidate(
                UUID.randomUUID().toString(),
                "PROPQUALIFICATION'",
                "PROP_QUALIFICATION",
                "PROPRIETOR",
                "12th",
                "12th",
                new SourceEvidence(
                        "user-config-default",
                        "Configured Default",
                        null,
                        "User-configured fixed default '12th' (not OCR-verified; requires employee confirmation)",
                        "USER_CONFIGURED_DEFAULT",
                        null,
                        null,
                        "USER_CONFIGURED_DEFAULT",
                        "Fixed Qualification Default",
                        null,
                        null,
                        null,
                        null
                ),
                "VALID",
                List.of("Configured default value '12th'; requires employee confirmation before export")
        );
        qualCand.setSourcePriority(50);
        qualCand.setConfidenceScore(0.75);
        qualCand.setValidationReason("Fixed default configured value '12th'; employee confirmation required");
        qualField.getCandidates().add(qualCand);
    }

    private void prioritizeNic5OnActivity(ProcessingSession session) {
        ExtractedField activity = session.getFields().get("FACTIVITY'");
        if (activity == null || activity.getCandidates().size() <= 1) return;
        List<FieldCandidate> nic5 = activity.getCandidates().stream()
                .filter(c -> c.getEvidence() != null && (
                        (c.getEvidence().sourceTable() != null && c.getEvidence().sourceTable().toUpperCase(Locale.ROOT).contains("NIC-5"))
                        || (c.getEvidence().sourceLabel() != null && c.getEvidence().sourceLabel().toUpperCase(Locale.ROOT).contains("NIC-5"))
                ))
                .toList();
        if (!nic5.isEmpty()) {
            activity.getCandidates().clear();
            activity.getCandidates().addAll(nic5);
        }
    }

    private void prioritizePanOnPropFatherName(ProcessingSession session) {
        ExtractedField fa = session.getFields().get("PROPFANAME'");
        ExtractedField prop = session.getFields().get("PROPNAME'");
        if (fa == null) return;
        String propNameVal = prop != null && !prop.getCandidates().isEmpty()
                ? prop.getCandidates().get(0).getNormalizedValue()
                : session.getProprietorNameResolved();
        // Enforce: never keep PROPFANAME' equal to PROPNAME'
        if (propNameVal != null && !propNameVal.isBlank()) {
            fa.getCandidates().removeIf(c -> propNameVal.equalsIgnoreCase(c.getNormalizedValue()));
        }
        if (fa.getCandidates().size() <= 1) return;
        List<FieldCandidate> panCands = fa.getCandidates().stream()
                .filter(c -> c.getEvidence() != null && "PAN_CARD".equals(c.getEvidence().documentType()))
                .toList();
        if (!panCands.isEmpty()) {
            fa.getCandidates().clear();
            fa.getCandidates().addAll(panCands);
        }
    }

    private boolean isKycSource(String docType) {
        return "PAN_CARD".equals(docType)
                || "AADHAAR_CARD".equals(docType)
                || "COMBINED_PAN_AADHAAR".equals(docType)
                || "GST_CERTIFICATE".equals(docType);
    }

    private boolean isProprietorPanIdentityField(String targetCode) {
        return "PROPNAME'".equals(targetCode) || "PROPFANAME'".equals(targetCode);
    }

    private boolean isVerifiedProprietorPanCandidate(
            String targetCode,
            InternalDocumentResultDto doc,
            SemanticCandidateDto candidate,
            String effectiveDocType,
            ProprietorIdentity proprietor,
            FirmIdentity firm
    ) {
        if (candidate == null || doc == null) return false;
        if (!("PAN_CARD".equals(effectiveDocType) || "COMBINED_PAN_AADHAAR".equals(effectiveDocType))) return false;
        String semanticLabel = candidate.semanticLabel() == null ? "" : candidate.semanticLabel().toUpperCase(Locale.ROOT);
        String sourceLabel = candidate.sourceLabel() == null ? "" : candidate.sourceLabel().toUpperCase(Locale.ROOT);
        String evidence = candidate.evidence() == null ? "" : candidate.evidence().toUpperCase(Locale.ROOT);
        if ("PROPNAME'".equals(targetCode)) {
            if (semanticLabel.contains("FATHER") || sourceLabel.contains("FATHER")) return false;
            if (!semanticLabel.contains("PAN_CARDHOLDER_NAME")
                    && !(sourceLabel.contains("NAME") && !sourceLabel.contains("FATHER"))
                    && !(sourceLabel.isBlank() && evidence.matches(".*\\bNAME\\s*[:\\-].*"))) return false;
        } else if (!semanticLabel.contains("PAN_FATHER_NAME")
                && !(sourceLabel.contains("FATHER") || sourceLabel.contains("PITA"))
                && !(sourceLabel.isBlank() && evidence.contains("FATHER"))) {
            return false;
        }

        String panOnSameDocument = doc.candidates() == null ? null : doc.candidates().stream()
                .filter(c -> "PROP_PAN".equals(c.semanticField()) && c.value() != null)
                .map(c -> c.value().replaceAll("\\s+", "").toUpperCase(Locale.ROOT))
                .findFirst().orElse(null);
        String verifiedPan = proprietor != null && proprietor.pan() != null
                ? proprietor.pan().replaceAll("\\s+", "").toUpperCase(Locale.ROOT) : null;
        if (verifiedPan == null && firm != null && firm.firmPan() != null) {
            verifiedPan = firm.firmPan().replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        }
        return verifiedPan != null && verifiedPan.equals(panOnSameDocument);
    }

    private int executionOrder(String docType) {
        if (docType == null) return 99;
        return switch (docType) {
            case "GST_CERTIFICATE" -> 1;
            case "UDYAM_CERTIFICATE" -> 2;
            case "PAN_CARD" -> 3;
            case "AADHAAR_CARD", "COMBINED_PAN_AADHAAR" -> 4;
            case "COMMERCIAL_CIBIL" -> 5;
            case "COMMERCIAL_CRIF" -> 6;
            case "PERSONAL_CIBIL" -> 7;
            case "PERSONAL_CRIF" -> 8;
            default -> 9;
        };
    }

    private boolean isScopeCompatible(String targetCode, String docType) {
        if (docType == null) {
            return true;
        }
        if (docType.startsWith("COMMERCIAL_") && (targetCode.startsWith("PCIBIL") || targetCode.startsWith("PCRIF"))) {
            return false;
        }
        if (docType.startsWith("PERSONAL_") && (targetCode.startsWith("FCCIBIL") || targetCode.startsWith("FCDATE") || targetCode.startsWith("FCRIF"))) {
            return false;
        }
        // Strict PAN-only source enforcement for PROPNAME' and PROPFANAME' (never CIBIL/CRIF/Aadhaar/GST/generic fallback)
        if ("PROPNAME'".equals(targetCode) || "PROPFANAME'".equals(targetCode)) {
            return "PAN_CARD".equals(docType) || "COMBINED_PAN_AADHAAR".equals(docType);
        }
        // KYC-only identity/address fields must come from KYC documents, never bureau report headers (e.g. bureau DOB)
        if ((docType.startsWith("PERSONAL_") || docType.startsWith("COMMERCIAL_"))
                && ("PROPDOB'".equals(targetCode) || "PROPADHAR'".equals(targetCode) || "PROPADD'".equals(targetCode))) {
            return false;
        }
        return true;
    }
}
