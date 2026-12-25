package com.officeocr.guarantor;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.dto.InternalOcrDtos.InternalDocumentResultDto;
import com.officeocr.dto.InternalOcrDtos.SemanticCandidateDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.entity.UploadedDocument;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.guarantor.GuarantorFilenameClassifier.Classification;
import com.officeocr.guarantor.GuarantorFilenameClassifier.MatchState;
import com.officeocr.personal.PersonalInfoExtractionService;
import com.officeocr.personal.PersonalInfoExtractionService.ExtractedPersonalInfo;
import com.officeocr.personal.PersonalInfoExtractionService.PersonalInfoItem;
import com.officeocr.summary.IndianCurrencyFormatter;
import com.officeocr.summary.OverdueSummaryGenerator;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Strictly isolated guarantor document extraction service for G1, G2, and G3 (42 unique fields).
 * - G1 documents populate ONLY g1Fields; G2 ONLY g2Fields; G3 ONLY g3Fields.
 * - Never leaks into FIRM/PROPRIETOR/PARTNER fields.
 * - Never overwrites manually verified/approved/corrected fields during reprocessing.
 * - Uses independent extraction for CIBIL vs CRIF reports and formats report dates as DD-MM-YYYY.
 * - Never logs raw PAN, Aadhaar, or report contents.
 */
@Service
public class GuarantorExtractionService {

    private static final Logger log = LoggerFactory.getLogger(GuarantorExtractionService.class);
    private static final DateTimeFormatter DD_MM_YYYY = DateTimeFormatter.ofPattern("dd-MM-uuuu");
    private static final Pattern PAN_RE = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final Pattern QUAL_RE = Pattern.compile(
            "(?im)^\\s*(?:educational\\s+qualification|qualification|education)\\s*[:\\-]\\s*(.+)$"
    );
    private static final Pattern BG_RE = Pattern.compile(
            "(?im)^\\s*(?:background|occupation|business\\s+experience|experience|employment\\s+details|profile)\\s*[:\\-]\\s*(.+)$"
    );
    private static final Pattern FATHER_EXPLICIT_RE = Pattern.compile(
            "(?im)^\\s*(?:father'?s?\\s+name|father\\s+name)\\s*[:\\-]\\s*(.+)$"
    );
    private static final Pattern MASKED_AADHAAR_RE = Pattern.compile(
            "(?i)(?:[X*]{4}[\\s-]?[X*]{4}[\\s-]?\\d{4}|\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}\\b)"
    );

    private final GuarantorFieldRegistryService registryService;
    private final GuarantorFilenameClassifier filenameClassifier;
    private final FieldNormalizationService normalizationService;
    private final IndianCurrencyFormatter currencyFormatter;
    private final OverdueSummaryGenerator overdueSummaryGenerator;
    private final PersonalInfoExtractionService personalInfoService;

    @org.springframework.beans.factory.annotation.Autowired
    public GuarantorExtractionService(
            GuarantorFieldRegistryService registryService,
            GuarantorFilenameClassifier filenameClassifier,
            FieldNormalizationService normalizationService,
            IndianCurrencyFormatter currencyFormatter,
            OverdueSummaryGenerator overdueSummaryGenerator,
            PersonalInfoExtractionService personalInfoService
    ) {
        this.registryService = registryService;
        this.filenameClassifier = filenameClassifier;
        this.normalizationService = normalizationService;
        this.currencyFormatter = currencyFormatter;
        this.overdueSummaryGenerator = overdueSummaryGenerator;
        this.personalInfoService = personalInfoService;
    }

    public GuarantorExtractionService(
            GuarantorFieldRegistryService registryService,
            GuarantorFilenameClassifier filenameClassifier,
            FieldNormalizationService normalizationService,
            IndianCurrencyFormatter currencyFormatter,
            OverdueSummaryGenerator overdueSummaryGenerator
    ) {
        this(registryService, filenameClassifier, normalizationService, currencyFormatter, overdueSummaryGenerator,
                new PersonalInfoExtractionService(normalizationService));
    }

    public record GuarantorDocInput(
            InternalDocumentResultDto resultDto,
            UploadedDocument uploadedDoc,
            String rawTextPreview
    ) {}

    public void ensureInitialized(ProcessingSession session) {
        for (int g = 1; g <= 3; g++) {
            Map<String, ExtractedField> map = session.getGuarantorFields(g);
            if (map.isEmpty()) {
                for (var def : registryService.getFieldsForGuarantor(g)) {
                    ExtractedField f = new ExtractedField(
                            def.rowNumber(), def.fieldCode(), def.description(), def.entityType(),
                            true, def.processingPhase() != null ? def.processingPhase() : 4,
                            def.extractionStrategy() != null ? def.extractionStrategy() : "DIRECT"
                    );
                    f.setStatus("MISSING");
                    f.setValidationStatus("MISSING");
                    f.setEmployeeVerificationStatus("PENDING_REVIEW");
                    map.put(def.fieldCode(), f);
                }
            }
        }
    }

    public void extractAllGuarantors(ProcessingSession session, List<GuarantorDocInput> inputs) {
        ensureInitialized(session);
        session.getUnassignedGuarantorDocuments().clear();

        // Group strictly by resolved guarantor number (never by upload order!)
        Map<Integer, List<GuarantorDocInput>> grouped = new HashMap<>();
        grouped.put(1, new ArrayList<>());
        grouped.put(2, new ArrayList<>());
        grouped.put(3, new ArrayList<>());

        for (GuarantorDocInput input : inputs) {
            if (input == null || input.resultDto() == null) continue;
            String fname = input.resultDto().filename();
            Integer userOverride = input.uploadedDoc() != null
                    ? session.getDocumentGuarantorOverrides().get(input.uploadedDoc().getDocumentId())
                    : null;

            Classification cls = filenameClassifier.classify(fname);
            if (userOverride != null && userOverride >= 1 && userOverride <= 3) {
                grouped.get(userOverride).add(input);
            } else if (cls.state() == MatchState.ASSIGNED && cls.guarantorNumber() != null) {
                grouped.get(cls.guarantorNumber()).add(input);
            } else if (cls.state() == MatchState.AMBIGUOUS) {
                session.getUnassignedGuarantorDocuments().add(
                        input.uploadedDoc() != null ? input.uploadedDoc().getDocumentId() : fname
                );
                if (input.uploadedDoc() != null) {
                    input.uploadedDoc().setStatus("REVIEW_REQUIRED");
                    List<String> w = new ArrayList<>(input.uploadedDoc().getWarnings());
                    String msg = "Guarantor number missing or ambiguous — please select G1, G2, or G3.";
                    if (!w.contains(msg)) w.add(msg);
                    input.uploadedDoc().setWarnings(w);
                }
            }
        }

        for (int g = 1; g <= 3; g++) {
            processSingleGuarantor(session, g, grouped.get(g));
            log.info("session={} guarantor=G{} docs={} event=guarantor_extraction_done",
                    session.getSessionId(), g, grouped.get(g).size());
        }
    }

    private void processSingleGuarantor(ProcessingSession session, int gNum, List<GuarantorDocInput> docs) {
        String prefix = "G" + gNum;
        Map<String, ExtractedField> fields = session.getGuarantorFields(gNum);

        // Reset ONLY non-protected fields (preserve employee-verified / manually corrected values!)
        for (ExtractedField ef : fields.values()) {
            if (isEmployeeProtected(ef)) {
                continue;
            }
            ef.getCandidates().clear();
            ef.getWarnings().clear();
            ef.setValue(null);
            ef.setSourceDocument(null);
            ef.setConfidenceScore(null);
            ef.setValidationReason(null);
            ef.setStatus("MISSING");
            ef.setValidationStatus("MISSING");
            ef.setEmployeeVerificationStatus("PENDING_REVIEW");
        }

        syncGuarantorConflicts(session, fields);

        if (docs == null || docs.isEmpty()) {
            return;
        }

        CreditReportFactsDto cibilFacts = null;
        CreditReportFactsDto crifFacts = null;
        String cibilSourceDoc = null;
        String crifSourceDoc = null;

        for (GuarantorDocInput input : docs) {
            InternalDocumentResultDto doc = input.resultDto();
            String fname = doc.filename();
            Classification fnCls = filenameClassifier.classify(fname);
            String contentType = doc.documentType() == null ? "UNKNOWN" : doc.documentType().toUpperCase(Locale.ROOT);
            String effectiveSubtype = (!"UNKNOWN".equals(contentType) && !"UNKNOWN_DOCUMENT".equals(contentType))
                    ? contentType
                    : fnCls.docSubtype();

            boolean filenameContentConflict = hasFilenameContentConflict(fnCls.docSubtype(), contentType);
            if (filenameContentConflict && input.uploadedDoc() != null) {
                List<String> w = new ArrayList<>(input.uploadedDoc().getWarnings());
                String warn = "Filename suggests " + fnCls.docSubtype() + " but content looks like " + contentType + "; flagged for review.";
                if (!w.contains(warn)) w.add(warn);
                input.uploadedDoc().setWarnings(w);
            }

            if (input.uploadedDoc() != null) {
                input.uploadedDoc().setDocumentType(prefix + "_" + effectiveSubtype);
            }

            // Collect structured credit report facts strictly per bureau (NEVER mix CIBIL and CRIF!)
            if (doc.creditReportFacts() != null) {
                for (CreditReportFactsDto cf : doc.creditReportFacts()) {
                    if (cf == null) continue;
                    if ("CIBIL".equalsIgnoreCase(cf.bureau()) && (cibilFacts == null || isRicher(cf, cibilFacts))) {
                        cibilFacts = cf;
                        cibilSourceDoc = fname;
                    } else if ("CRIF".equalsIgnoreCase(cf.bureau()) && (crifFacts == null || isRicher(cf, crifFacts))) {
                        crifFacts = cf;
                        crifSourceDoc = fname;
                    }
                }
            }

            if (doc.candidates() != null) {
                for (SemanticCandidateDto sc : doc.candidates()) {
                    if (sc.value() == null || sc.value().isBlank()) continue;
                    String sem = sc.semanticField() == null ? "" : sc.semanticField().toUpperCase(Locale.ROOT);
                    String cardDocType = sc.documentType() != null && !sc.documentType().isBlank()
                            ? sc.documentType().toUpperCase(Locale.ROOT)
                            : effectiveSubtype;
                    String targetCode = mapSemanticToGuarantorField(prefix, sem, cardDocType);
                    if (targetCode == null) continue;

                    // Guard: CIBIL fields ONLY from CIBIL; CRIF fields ONLY from CRIF!
                    if ((targetCode.endsWith("CIBIL'") || targetCode.endsWith("CIBILDATE'")) && !cardDocType.contains("CIBIL")) {
                        continue;
                    }
                    if ((targetCode.endsWith("CRIF'") || targetCode.endsWith("CRIFDATE'")) && !cardDocType.contains("CRIF")) {
                        continue;
                    }

                    // Format & validate candidate
                    String normVal = normalizeGuarantorValue(targetCode, sc.value());
                    if (normVal == null || normVal.isBlank()) continue;

                    List<String> cWarnings = new ArrayList<>();
                    String valStatus = "VALID";
                    if (filenameContentConflict) {
                        cWarnings.add("Filename/content type mismatch; employee verification recommended.");
                        valStatus = "REVIEW_REQUIRED";
                    }
                    if (targetCode.endsWith("PAN'") && !PAN_RE.matcher(normVal).matches()) {
                        cWarnings.add("Invalid PAN format; expected [A-Z]{5}[0-9]{4}[A-Z].");
                        valStatus = "INVALID";
                    }
                    if (targetCode.endsWith("DOB'") && normVal.matches("^\\d{4}$")) {
                        // Never manufacture complete DOB from year of birth alone!
                        continue;
                    }
                    if (sc.validationStatus() != null && "REVIEW_REQUIRED".equals(sc.validationStatus())) {
                        valStatus = "REVIEW_REQUIRED";
                    }

                    int priority = priorityOf(targetCode, cardDocType);
                    SourceEvidence ev = new SourceEvidence(
                            doc.documentId(), fname, sc.pageNumber(),
                            maskSensitiveText(sc.evidence()),
                            sc.extractionMethod() != null ? sc.extractionMethod() : doc.ocrEngine(),
                            sc.ocrConfidence(), sc.boundingBox(),
                            cardDocType, sc.sourceLabel(), sc.sourceTable(), null,
                            sc.pageWidth(), sc.pageHeight(), sc.templateId(), sc.cardType(),
                            sc.ocrEngine() != null ? sc.ocrEngine() : doc.ocrEngine(),
                            sc.documentHash(), sc.sectionHeading(), sc.domPath(),
                            sc.tableIndex(), sc.rowIndex(), sc.columnIndex()
                    );
                    addCandidate(fields.get(targetCode), targetCode, sem, prefix, sc.rawValue(), normVal, ev, valStatus, priority, cWarnings, sc.ocrConfidence());
                }
            }

            // Multi-document personal info extraction across ALL doc types (CIBIL, CRIF, HTML, PDF, Aadhaar, PAN, Profile, TXT)
            String text = input.rawTextPreview();
            if (text != null && !text.isBlank()) {
                ExtractedPersonalInfo pInfo = personalInfoService.extractFromText(
                        text, doc.documentId(), fname, effectiveSubtype, 1, doc.ocrEngine()
                );
                for (PersonalInfoItem item : pInfo.items()) {
                    String mappedCode = mapSemanticToGuarantorField(prefix, item.semanticField(), effectiveSubtype);
                    if (mappedCode == null) continue;
                    int pri = priorityOf(mappedCode, effectiveSubtype) + (item.primary() ? 5 : 0);
                    String valStatus = "VALID";
                    List<String> itemWarnings = new ArrayList<>();
                    if (filenameContentConflict) {
                        valStatus = "REVIEW_REQUIRED";
                        itemWarnings.add("Filename/content type mismatch; employee verification recommended.");
                    }
                    if (mappedCode.endsWith("PAN'") && !PAN_RE.matcher(item.value().toUpperCase(Locale.ROOT)).matches()) {
                        valStatus = "INVALID";
                        itemWarnings.add("Invalid PAN format; expected [A-Z]{5}[0-9]{4}[A-Z].");
                    }
                    SourceEvidence ev = new SourceEvidence(
                            doc.documentId(), fname, item.pageNumber(),
                            maskSensitiveText(item.evidence()),
                            doc.ocrEngine(), 0.90, null,
                            effectiveSubtype, item.label(), null, null,
                            null, null, null, null, doc.ocrEngine(),
                            null, null, null, null, null, null
                    );
                    addCandidate(fields.get(mappedCode), mappedCode, item.semanticField(), prefix,
                            maskIfSensitive(mappedCode, item.value()), item.value(), ev, valStatus, pri, itemWarnings, 0.90);
                }
            }
        }

        // Resolve each non-protected direct field by priority + conflict detection
        for (ExtractedField ef : fields.values()) {
            String code = ef.getFieldCode();
            if (isEmployeeProtected(ef)) continue;
            if (code.endsWith("CIBILBRIEF'") || code.endsWith("CRIFBRIEF'")) continue;
            if (code.equals(prefix + "QUALIFICATION'") && ef.getCandidates().isEmpty()) {
                ef.setValue("12th");
                ef.setStatus("DEFAULT");
                ef.setValidationStatus("NEEDS_REVIEW");
                ef.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
                ef.setValidationReason("Configured default. Confirm the qualification before export.");
            } else {
                resolveDirectField(ef);
            }
        }

        // Independent CIBIL & CRIF briefs (never copy across bureaus!)
        populateCreditBrief(fields.get(prefix + "CIBILBRIEF'"), fields.get(prefix + "CIBIL'"), fields.get(prefix + "CIBILDATE'"),
                cibilFacts, cibilSourceDoc, "CIBIL");
        populateCreditBrief(fields.get(prefix + "CRIFBRIEF'"), fields.get(prefix + "CRIF'"), fields.get(prefix + "CRIFDATE'"),
                crifFacts, crifSourceDoc, "CRIF");
        // Factual guarantor background from verified facts only (never invent financial strength/experience)
        populateGuarantorBackground(fields, prefix);
        syncGuarantorConflicts(session, fields);
    }

    private void populateGuarantorBackground(Map<String, ExtractedField> fields, String prefix) {
        ExtractedField bgField = fields.get(prefix + "BACKGROUND'");
        if (bgField == null || isEmployeeProtected(bgField)) return;
        if (bgField.getValue() != null && !bgField.getValue().isBlank() && "EXTRACTED".equals(bgField.getStatus())) {
            return;
        }
        String name = fields.get(prefix + "NAME'") != null ? fields.get(prefix + "NAME'").getValue() : null;
        String dobStr = fields.get(prefix + "DOB'") != null ? fields.get(prefix + "DOB'").getValue() : null;
        String addr = fields.get(prefix + "ADD'") != null ? fields.get(prefix + "ADD'").getValue() : null;
        ExtractedField qualF = fields.get(prefix + "QUALIFICATION'");
        String qual = qualF != null ? qualF.getValue() : null;
        if (name == null || name.isBlank()) return;

        List<String> lines = new ArrayList<>();
        StringBuilder p1 = new StringBuilder("• ").append(name.trim());
        if (dobStr != null && !dobStr.isBlank()) {
            LocalDate dob = normalizationService.parseUnambiguousDate(dobStr);
            if (dob != null) {
                int yrs = java.time.Period.between(dob, LocalDate.now(com.officeocr.validation.FieldValidationService.INDIA_ZONE)).getYears();
                if (yrs >= 18 && yrs <= 110) {
                    p1.append(", aged ").append(yrs).append(" years,");
                }
            }
        }
        p1.append(" is a guarantor to the credit facility.");
        lines.add(p1.toString());
        if (addr != null && !addr.isBlank()) {
            lines.add("• Residing at " + addr.trim() + ".");
        }
        if (qual != null && !qual.isBlank()) {
            lines.add("• Recorded educational qualification is " + qual.trim() + ".");
        }
        bgField.setValue(String.join("\n\n", lines));
        bgField.setStatus("GENERATED");
        bgField.setValidationStatus("NEEDS_REVIEW");
        bgField.setConfidenceScore(0.80);
        bgField.setSourceDocument("Verified Guarantor Facts");
        bgField.setEmployeeVerificationStatus("PENDING_REVIEW");
        bgField.setValidationReason("Generated from verified guarantor facts; review before export");
    }

    public ExtractedField applyGuarantorFieldAction(
            ProcessingSession session,
            String inputCode,
            String action,
            String candidateId,
            String manualValue,
            String reason
    ) {
        String fieldCode = com.officeocr.service.FieldRegistryService.canonicalKey(inputCode) + "'";
        Integer gNum = registryService.parseGuarantorNumberFromField(fieldCode);
        if (gNum == null) {
            throw new IllegalArgumentException("Not a valid guarantor field code: " + fieldCode);
        }
        ExtractedField ef = session.getGuarantorFields(gNum).get(fieldCode);
        if (ef == null) {
            throw new IllegalArgumentException("Guarantor field not found: " + fieldCode);
        }
        String normAction = action == null ? "" : action.trim().toUpperCase(Locale.ROOT);
        switch (normAction) {
            case "CONFIRM", "APPROVE" -> {
                if (ef.getValue() == null || ef.getValue().isBlank()) {
                    throw new IllegalArgumentException("Cannot confirm empty field: " + fieldCode);
                }
                ef.setStatus("CONFIRMED");
                ef.setValidationStatus("CONFIRMED");
                ef.setEmployeeVerificationStatus("APPROVED");
                ef.setValidationReason(reason != null && !reason.isBlank() ? reason.trim() : "Confirmed by employee");
            }
            case "MANUAL_CORRECT", "EDIT" -> {
                String clean = manualValue == null ? "" : manualValue.trim();
                if (clean.isEmpty()) {
                    throw new IllegalArgumentException("Manual value cannot be blank");
                }
                if (fieldCode.endsWith("PAN'") && !PAN_RE.matcher(clean.toUpperCase(Locale.ROOT)).matches()) {
                    throw new IllegalArgumentException("Invalid PAN format; expected [A-Z]{5}[0-9]{4}[A-Z]");
                }
                if ((fieldCode.endsWith("NAME'") || fieldCode.endsWith("FANAME'"))
                        && !PersonalInfoExtractionService.isPlausiblePersonName(clean)) {
                    throw new IllegalArgumentException("Invalid person name");
                }
                if (fieldCode.endsWith("EMAILID'") && !clean.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
                    throw new IllegalArgumentException("Invalid email address");
                }
                if (fieldCode.endsWith("MOBNO'") && !clean.replaceAll("[\\s-]+", "").replaceFirst("^\\+91", "").matches("[6-9][0-9]{9}")) {
                    throw new IllegalArgumentException("Invalid Indian mobile number");
                }
                ef.setValue(normalizeGuarantorValue(fieldCode, clean));
                ef.setStatus("CONFIRMED");
                ef.setValidationStatus("CONFIRMED");
                ef.setEmployeeVerificationStatus("MANUALLY_CORRECTED");
                ef.setSourceDocument("Manual Entry");
                ef.setValidationReason(reason != null && !reason.isBlank() ? reason.trim() : "Manually corrected by employee (protected on reprocess)");
            }
            case "SELECT_CANDIDATE" -> {
                FieldCandidate chosen = ef.getCandidates().stream()
                        .filter(c -> Objects.equals(c.getCandidateId(), candidateId))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Candidate not found: " + candidateId));
                ef.setValue(chosen.getNormalizedValue());
                ef.setSourceDocument(chosen.getEvidence() != null ? chosen.getEvidence().documentName() : null);
                ef.setStatus("CONFIRMED");
                ef.setValidationStatus("CONFIRMED");
                ef.setEmployeeVerificationStatus("APPROVED");
                ef.setValidationReason("Employee selected candidate from " + ef.getSourceDocument());
            }
            case "REJECT" -> {
                ef.setValue(null);
                ef.setStatus("MISSING");
                ef.setValidationStatus("MISSING");
                ef.setEmployeeVerificationStatus("PENDING_REVIEW");
                ef.setValidationReason(reason != null && !reason.isBlank() ? reason.trim() : "Rejected by employee");
            }
            default -> throw new IllegalArgumentException("Unsupported guarantor action: " + action);
        }
        if ("CONFIRMED".equals(ef.getStatus())) {
            session.getConflicts().removeIf(c -> fieldCode.equals(c.fieldCode()));
        }
        if (fieldCode.endsWith("NAME'") || fieldCode.endsWith("DOB'") || fieldCode.endsWith("ADD'") || fieldCode.endsWith("QUALIFICATION'")) {
            populateGuarantorBackground(session.getGuarantorFields(gNum), "G" + gNum);
        }
        return ef;
    }

    private void syncGuarantorConflicts(ProcessingSession session, Map<String, ExtractedField> fields) {
        session.getConflicts().removeIf(conflict -> fields.containsKey(conflict.fieldCode()));
        for (ExtractedField field : fields.values()) {
            if ("CONFLICT_PENDING".equals(field.getStatus())) {
                session.getConflicts().add(new com.officeocr.entity.FieldConflict(
                        field.getFieldCode(), field.getDescription(), List.copyOf(field.getCandidates()),
                        null, false, field.getValidationReason(), "CONFIRMATION_REQUIRED"));
            }
        }
    }

    private void populateCreditBrief(
            ExtractedField briefField,
            ExtractedField scoreField,
            ExtractedField dateField,
            CreditReportFactsDto facts,
            String sourceDoc,
            String bureau
    ) {
        if (briefField == null || isEmployeeProtected(briefField)) return;
        String score = firstNonBlank(scoreField != null ? scoreField.getValue() : null, facts != null ? facts.scoreOrRank() : null);
        String rawDate = firstNonBlank(dateField != null ? dateField.getValue() : null, facts != null ? facts.reportDate() : null);
        LocalDate parsedDate = rawDate != null ? normalizationService.parseUnambiguousDate(rawDate) : null;
        String date = parsedDate != null ? parsedDate.format(DateTimeFormatter.ofPattern("dd/MM/uuuu")) : rawDate;
        if (score == null && date == null && facts == null) {
            briefField.setValue(null);
            briefField.setStatus("MISSING");
            briefField.setValidationStatus("MISSING");
            return;
        }
        boolean isCibil = "CIBIL".equalsIgnoreCase(bureau);
        String ref = facts != null ? firstNonBlank(facts.reportReference()) : null;
        Integer total = facts != null ? facts.totalAccounts() : null;
        Integer active = facts != null ? facts.activeAccounts() : null;
        String outRs = facts != null ? currencyFormatter.formatProposalRupees(facts.outstandingAmount(), facts.amountUnit()) : null;

        List<String> paragraphs = new ArrayList<>();
        if (isCibil) {
            StringBuilder p1 = new StringBuilder();
            p1.append("Having CIBIL Score of ").append(score != null ? score : "Not reported");
            if (date != null) p1.append(" as per CIBIL Report dated ").append(date);
            if (ref != null) p1.append(" vide order no. ").append(ref);
            p1.append(".");
            paragraphs.add(p1.toString());

            if (total != null || active != null || outRs != null) {
                String tStr = total != null ? String.format(Locale.ROOT, "-%02d-", Math.max(0, total)) : "N/A";
                String aStr = active != null ? String.format(Locale.ROOT, "-%02d-", Math.max(0, active)) : "N/A";
                String acctWord = (total != null && total == 1) ? "account" : "accounts";
                String openWord = (active != null && active == 1) ? "account is" : "accounts are";
                StringBuilder p2 = new StringBuilder();
                p2.append("There is a total of ").append(tStr).append(" ").append(acctWord)
                        .append(" reported in the CIBIL");
                if (active != null) {
                    p2.append(" out of which ").append(aStr).append(" ").append(openWord).append(" in open status");
                }
                if (outRs != null) {
                    p2.append(", total current outstanding balance of ").append(outRs);
                }
                p2.append(".");
                paragraphs.add(p2.toString());
            }
        } else {
            StringBuilder p1 = new StringBuilder();
            p1.append("Having CRIF score of ").append(score != null ? score : "Not reported");
            if (date != null) p1.append(" as per report dated ").append(date);
            if (ref != null) p1.append(" vide ref no.").append(ref);
            p1.append(".");
            paragraphs.add(p1.toString());

            if (total != null || active != null || outRs != null) {
                String tStr = total != null ? String.format(Locale.ROOT, "-%02d-", Math.max(0, total)) : "N/A";
                String aStr = active != null ? String.format(Locale.ROOT, "-%02d-", Math.max(0, active)) : "N/A";
                String acctWord = (total != null && total == 1) ? "account" : "accounts";
                String actWord = (active != null && active == 1) ? "account is" : "accounts are";
                StringBuilder p2 = new StringBuilder();
                p2.append("There is a total ").append(tStr).append(" ").append(acctWord).append(" reported");
                if (active != null) {
                    p2.append(" out of which ").append(aStr).append(" ").append(actWord).append(" in active status");
                }
                if (outRs != null) {
                    p2.append(" with total current outstanding of ").append(outRs);
                }
                p2.append(".");
                paragraphs.add(p2.toString());
            }
        }

        if (facts != null) {
            String ov = overdueSummaryGenerator.generate(facts);
            if (ov != null && !ov.isBlank()) {
                paragraphs.add(ov);
            }
        }

        boolean complete = score != null && date != null && total != null && active != null && outRs != null;
        briefField.setValue(String.join("\n\n", paragraphs));
        briefField.setSourceDocument(firstNonBlank(sourceDoc, facts != null ? facts.sourceDocument() : null,
                scoreField != null ? scoreField.getSourceDocument() : null));
        briefField.setStatus(complete ? "GENERATED" : "PARTIAL");
        briefField.setValidationStatus(complete ? "VALIDATED" : "NEEDS_REVIEW");
        briefField.setConfidenceScore(complete ? 0.90 : 0.60);
        briefField.setEmployeeVerificationStatus("PENDING_REVIEW");
        briefField.setValidationReason(complete
                ? "Generated using approved banking proposal template from " + bureau + " report"
                : "Partial summary generated from available " + bureau + " facts; review missing details");
    }

    private void resolveDirectField(ExtractedField ef) {
        List<FieldCandidate> cands = ef.getCandidates();
        if (cands.isEmpty()) {
            ef.setValue(null);
            ef.setStatus("MISSING");
            ef.setValidationStatus("MISSING");
            return;
        }
        cands.sort(Comparator
                .comparingInt((FieldCandidate c) -> "INVALID".equals(c.getValidationStatus()) ? 2 : ("REVIEW_REQUIRED".equals(c.getValidationStatus()) ? 1 : 0))
                .thenComparing(Comparator.comparingInt(FieldCandidate::getSourcePriority).reversed())
                .thenComparing(c -> c.getConfidenceScore() != null ? -c.getConfidenceScore() : 0.0));

        // Deduplicate normalized distinct values for conflict detection
        List<String> distinctVals = cands.stream()
                .filter(c -> !"INVALID".equals(c.getValidationStatus()))
                .map(c -> normalizeForCompare(ef.getFieldCode(), c.getNormalizedValue()))
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();

        FieldCandidate top = cands.get(0);
        ef.setValue(top.getNormalizedValue());
        ef.setSourceDocument(top.getEvidence() != null ? top.getEvidence().documentName() : null);
        ef.setConfidenceScore(top.getConfidenceScore());

        if (distinctVals.size() > 1) {
            ef.setValue(null);
            ef.setStatus("CONFLICT_PENDING");
            ef.setValidationStatus("NEEDS_REVIEW");
            ef.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            ef.getWarnings().add("Conflicting values detected across guarantor documents; please review and select verified value.");
            ef.setValidationReason("Conflict between " + distinctVals.size() + " distinct candidate values");
        } else if ("INVALID".equals(top.getValidationStatus())) {
            ef.setStatus("INVALID");
            ef.setValidationStatus("INVALID");
            ef.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            ef.setValidationReason(String.join("; ", top.getWarnings()));
        } else if ("REVIEW_REQUIRED".equals(top.getValidationStatus())) {
            ef.setStatus("REVIEW_REQUIRED");
            ef.setValidationStatus("NEEDS_REVIEW");
            ef.setEmployeeVerificationStatus("CONFIRMATION_REQUIRED");
            ef.setValidationReason(String.join("; ", top.getWarnings()));
        } else {
            ef.setStatus("EXTRACTED");
            ef.setValidationStatus("VALIDATED");
            ef.setEmployeeVerificationStatus("PENDING_REVIEW");
            ef.setValidationReason("Extracted from " + ef.getSourceDocument() + " (Priority " + top.getSourcePriority() + ")");
        }
    }

    private void addCandidate(
            ExtractedField target, String fieldCode, String semantic, String entityType,
            String rawVal, String normVal, SourceEvidence ev, String valStatus,
            int priority, List<String> warnings, Double ocrConf
    ) {
        if (target == null || isEmployeeProtected(target)) return;
        // Reject semantically invalid names (e.g. "D.O.B:22/10/1988") and heading-only background/qualification
        if ((fieldCode.endsWith("NAME'") || fieldCode.endsWith("FANAME'"))
                && !PersonalInfoExtractionService.isPlausiblePersonName(normVal)) {
            return;
        }
        if ((fieldCode.endsWith("BACKGROUND'") || fieldCode.endsWith("QUALIFICATION'"))
                && !PersonalInfoExtractionService.isPlausibleBackgroundOrQualification(normVal)) {
            return;
        }
        boolean dup = target.getCandidates().stream().anyMatch(c ->
                Objects.equals(c.getNormalizedValue(), normVal)
                        && c.getEvidence() != null && ev != null
                        && Objects.equals(c.getEvidence().documentName(), ev.documentName())
                        && Objects.equals(c.getEvidence().pageNumber(), ev.pageNumber()));
        if (dup) return;

        FieldCandidate fc = new FieldCandidate(
                UUID.randomUUID().toString(), fieldCode, semantic, entityType,
                maskIfSensitive(fieldCode, rawVal), normVal, ev, valStatus, new ArrayList<>(warnings)
        );
        fc.setSourcePriority(priority);
        double baseConf = ocrConf != null ? ocrConf : 0.85;
        double conf = Math.min(0.98, Math.max(0.20, (baseConf * 0.7) + ((priority / 100.0) * 0.3)));
        fc.setConfidenceScore(Math.round(conf * 1000.0) / 1000.0);
        target.getCandidates().add(fc);
    }

    private String mapSemanticToGuarantorField(String prefix, String sem, String docType) {
        return switch (sem) {
            case "PROP_NAME", "FIRM_NAME" -> docType.contains("COMMERCIAL") ? null : prefix + "NAME'";
            case "PROP_FATHER_NAME" -> prefix + "FANAME'";
            case "PROP_ADDRESS" -> prefix + "ADD'";
            case "PROP_PAN" -> prefix + "PAN'";
            case "PROP_DOB" -> prefix + "DOB'";
            case "PROP_AADHAAR" -> prefix + "ADHAR'";
            case "PROP_EMAIL" -> prefix + "EMAILID'";
            case "PROP_MOBILE" -> prefix + "MOBNO'";
            case "PROP_QUALIFICATION" -> prefix + "QUALIFICATION'";
            case "PROP_BACKGROUND" -> prefix + "BACKGROUND'";
            case "PERS_CIBIL_SCORE" -> prefix + "CIBIL'";
            case "PERS_CIBIL_DATE" -> prefix + "CIBILDATE'";
            case "PERS_CRIF_SCORE" -> prefix + "CRIF'";
            case "PERS_CRIF_DATE" -> prefix + "CRIFDATE'";
            default -> null;
        };
    }

    private int priorityOf(String fieldCode, String docType) {
        if (fieldCode.endsWith("NAME'") || fieldCode.endsWith("DOB'")) {
            if (docType.contains("PAN") && !docType.equals("COMBINED_PAN_AADHAAR")) return 100;
            if (docType.contains("COMBINED_PAN_AADHAAR")) return 95;
            if (docType.contains("AADHAAR")) return 90;
            if (docType.contains("CIBIL")) return 70;
            if (docType.contains("CRIF")) return 60;
            if (docType.contains("PROFILE")) return 80;
            return 50;
        }
        if (fieldCode.endsWith("FANAME'")) {
            if (docType.contains("PAN")) return 100;
            if (docType.contains("AADHAAR")) return 85;
            if (docType.contains("CIBIL")) return 70;
            if (docType.contains("CRIF")) return 60;
            return 75;
        }
        if (fieldCode.endsWith("PAN'")) {
            if (docType.contains("PAN")) return 100;
            if (docType.contains("CIBIL")) return 70;
            if (docType.contains("CRIF")) return 60;
            return 50;
        }
        if (fieldCode.endsWith("ADHAR'")) {
            if (docType.contains("AADHAAR")) return 100;
            if (docType.contains("CIBIL")) return 70;
            if (docType.contains("CRIF")) return 60;
            return 50;
        }
        if (fieldCode.endsWith("ADD'")) {
            if (docType.contains("AADHAAR")) return 100;
            if (docType.contains("PROFILE")) return 85;
            if (docType.contains("CIBIL")) return 70;
            if (docType.contains("CRIF")) return 60;
            return 50;
        }
        if (fieldCode.endsWith("EMAILID'") || fieldCode.endsWith("MOBNO'")) {
            if (docType.contains("PROFILE") || docType.contains("APPLICATION")) return 100;
            if (docType.contains("CIBIL")) return 70;
            if (docType.contains("CRIF")) return 60;
            return 50;
        }
        return 100;
    }

    private String normalizeGuarantorValue(String fieldCode, String val) {
        if (val == null) return null;
        String t = normalizationService.normalizeWhitespace(val);
        if (fieldCode.endsWith("PAN'")) return t.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        if (fieldCode.endsWith("CIBILDATE'") || fieldCode.endsWith("CRIFDATE'") || fieldCode.endsWith("DOB'")) {
            return formatDdMmYyyy(t);
        }
        return t;
    }

    private String formatDdMmYyyy(String raw) {
        if (raw == null || raw.isBlank()) return null;
        LocalDate d = normalizationService.parseUnambiguousDate(raw);
        return d != null ? d.format(DD_MM_YYYY) : raw.trim();
    }

    private String normalizeForCompare(String fieldCode, String val) {
        if (val == null) return "";
        if (fieldCode.endsWith("NAME'") || fieldCode.endsWith("FANAME'")) {
            // Token-order, honorific, and punctuation invariant so "SHRI MAHENDRABHAI VALJIBHAI NAVAR" == "Navar Mahendrabhai Valjibhai"
            java.util.Set<String> stop = java.util.Set.of("SHRI", "SMT", "MR", "MRS", "MS", "KUMARI", "MISS", "DR");
            return java.util.Arrays.stream(val.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9\\s]", " ").trim().split("\\s+"))
                    .filter(t -> !t.isEmpty() && !stop.contains(t))
                    .sorted()
                    .reduce((a, b) -> a + " " + b)
                    .orElse("");
        }
        if (fieldCode.endsWith("ADD'")) {
            // Group guarantor addresses by 6-digit PIN code so clean CRIF/CIBIL and noisy Aadhaar OCR for the same residence don't falsely conflict
            Matcher pm = Pattern.compile("\\b([1-9]\\d{5})\\b").matcher(val);
            if (pm.find()) {
                return "PIN:" + pm.group(1);
            }
        }
        return val.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }

    private boolean isEmployeeProtected(ExtractedField ef) {
        if (ef == null) return false;
        return "CONFIRMED".equals(ef.getStatus())
                || "APPROVED".equals(ef.getStatus())
                || "CORRECTED".equals(ef.getStatus())
                || "APPROVED".equalsIgnoreCase(ef.getEmployeeVerificationStatus())
                || "CORRECTED".equalsIgnoreCase(ef.getEmployeeVerificationStatus())
                || "MANUALLY_CORRECTED".equalsIgnoreCase(ef.getEmployeeVerificationStatus());
    }

    private boolean hasFilenameContentConflict(String fnSub, String contentSub) {
        if (fnSub == null || contentSub == null) return false;
        if ("UNKNOWN".equals(fnSub) || "UNKNOWN".equals(contentSub) || "UNKNOWN_DOCUMENT".equals(contentSub)) return false;
        if ("COMBINED_PAN_AADHAAR".equals(contentSub) && (fnSub.equals("PAN_CARD") || fnSub.equals("AADHAAR_CARD"))) return false;
        if ("COMBINED_PAN_AADHAAR".equals(fnSub) && (contentSub.equals("PAN_CARD") || contentSub.equals("AADHAAR_CARD"))) return false;
        return !fnSub.equalsIgnoreCase(contentSub);
    }

    private boolean isRicher(CreditReportFactsDto a, CreditReportFactsDto b) {
        int sa = (a.scoreOrRank() != null ? 2 : 0) + (a.reportDate() != null ? 2 : 0) + (a.outstandingAmount() != null ? 1 : 0);
        int sb = (b.scoreOrRank() != null ? 2 : 0) + (b.reportDate() != null ? 2 : 0) + (b.outstandingAmount() != null ? 1 : 0);
        return sa > sb;
    }

    private String maskIfSensitive(String fieldCode, String raw) {
        if (raw == null) return null;
        if (fieldCode.endsWith("PAN'") && raw.length() >= 10) {
            return raw.substring(0, 2) + "******" + raw.substring(raw.length() - 2);
        }
        if (fieldCode.endsWith("ADHAR'")) {
            return maskAadhaar(raw);
        }
        return raw;
    }

    private String maskAadhaar(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12) return "XXXX XXXX " + digits.substring(8);
        return raw;
    }

    private String maskSensitiveText(String text) {
        if (text == null) return null;
        String masked = text.replaceAll("\\b([A-Z]{2})[A-Z]{3}[0-9]{4}([A-Z])\\b", "$1******$2");
        return masked.replaceAll("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?(\\d{4})\\b", "XXXX XXXX $1");
    }

    private String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }
}

