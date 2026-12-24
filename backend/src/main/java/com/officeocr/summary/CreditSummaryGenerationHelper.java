package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.FieldCandidate;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.SourceEvidence;
import com.officeocr.entity.SummaryEvidence;
import com.officeocr.extraction.FieldNormalizationService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Shared generation logic for the four credit bureau brief fields (FCBRIEF', FCRIFBRIEF', PCIBILBRIEF', PCRIFBRIEF')
 * using banking proposal templates, -XX- account formatting, Rs.X,XX,XXX/- Indian grouping,
 * reusable OverdueSummaryGenerator, and strict report isolation.
 */
@Component
class CreditSummaryGenerationHelper {

    record Spec(
            String summaryFieldCode,
            String bureau,
            String reportScope,
            String subjectFieldCode,
            String scoreFieldCode,
            String dateFieldCode,
            String reportLabel,
            String facilitySingular,
            String facilityPlural,
            boolean firmPrefix,
            boolean useOriginalPersonalCrifDate
    ) {}

    record Outcome(
            String text,
            String status,
            String validationStatus,
            String verificationStatus,
            SummaryEvidence evidence,
            List<String> warnings
    ) {}

    private final CreditReportFactsAggregator factsAggregator;
    private final SummaryTemplateRegistry templateRegistry;
    private final IndianCurrencyFormatter currencyFormatter;
    private final OverdueSummaryGenerator overdueSummaryGenerator;
    private final FieldNormalizationService normalizationService;
    private final SummaryEvidenceValidator validator;

    CreditSummaryGenerationHelper(
            CreditReportFactsAggregator factsAggregator,
            SummaryTemplateRegistry templateRegistry,
            IndianCurrencyFormatter currencyFormatter,
            OverdueSummaryGenerator overdueSummaryGenerator,
            FieldNormalizationService normalizationService,
            SummaryEvidenceValidator validator
    ) {
        this.factsAggregator = factsAggregator;
        this.templateRegistry = templateRegistry;
        this.currencyFormatter = currencyFormatter;
        this.overdueSummaryGenerator = overdueSummaryGenerator;
        this.normalizationService = normalizationService;
        this.validator = validator;
    }

    Outcome generate(ProcessingSession session, Spec spec) {
        var selected = factsAggregator.selectForBureau(session, spec.bureau(), spec.reportScope());
        CreditReportFactsDto facts = selected.primaryReport();

        List<String> warnings = new ArrayList<>(selected.warnings());
        ExtractedField subjField = session.getFields().get(spec.subjectFieldCode());
        ExtractedField scoreField = session.getFields().get(spec.scoreFieldCode());
        ExtractedField dateField = session.getFields().get(spec.dateFieldCode());

        String subjectName = firstNonBlank(valueOf(subjField),
                "COMMERCIAL".equals(spec.reportScope()) ? session.getFirmNameResolved() : session.getProprietorNameResolved(),
                facts != null ? facts.subjectName() : null);
        String score = firstNonBlank(valueOf(scoreField), facts != null ? facts.scoreOrRank() : null);
        String rawDate = resolveReportDate(session, spec, dateField, facts, warnings);
        boolean proprietorCrif = "PCRIFBRIEF'".equals(spec.summaryFieldCode());
        if (proprietorCrif) {
            score = facts == null ? null : facts.scoreOrRank();
            rawDate = facts == null ? null : facts.reportDate();
        }
        LocalDate parsedDate = rawDate != null ? normalizationService.parseUnambiguousDate(rawDate) : null;
        String printedDate = parsedDate != null ? templateRegistry.formatProposalDate(parsedDate) : rawDate;

        boolean hasUpstreamConflictOrInvalid = isBlockedSource(subjField) || isBlockedSource(scoreField) || isBlockedSource(dateField);
        if (isBlockedSource(subjField)) warnings.add("Upstream field " + spec.subjectFieldCode() + " requires review (" + subjField.getStatus() + ").");
        if (isBlockedSource(scoreField)) warnings.add("Upstream field " + spec.scoreFieldCode() + " requires review (" + scoreField.getStatus() + ").");
        if (isBlockedSource(dateField)) warnings.add("Upstream field " + spec.dateFieldCode() + " requires review (" + dateField.getStatus() + ").");

        // Personal reports MUST NOT fall back across identities when excluded/unverified
        if ((score == null && printedDate == null && facts == null)
                || ("PERSONAL".equals(spec.reportScope()) && facts == null && score == null && printedDate == null)) {
            SummaryEvidence emptyEv = buildEvidence(spec, null, List.of(), List.of(), Map.of(), List.of(),
                    List.of(), "MISSING_DATA", 0.0, warnings, null);
            return new Outcome(null, "MISSING_DATA", "MISSING", "PENDING_REVIEW", emptyEv, warnings);
        }

        String reportRef = facts != null && facts.reportReference() != null && !facts.reportReference().isBlank()
                ? facts.reportReference().trim() : null;
        if (reportRef == null && facts != null) {
            warnings.add("Report reference/order number missing in " + spec.summaryFieldCode() + ".");
        }

        // Validate active/open <= total accounts
        Integer totalAccts = facts != null ? facts.totalAccounts() : null;
        Integer activeAccts = facts != null ? facts.activeAccounts() : null;
        String calcMethod = facts != null ? facts.totalsSource() : null;
        if (totalAccts == null && activeAccts != null && facts != null && facts.closedAccounts() != null) {
            totalAccts = activeAccts + facts.closedAccounts();
            calcMethod = "DERIVED_ACTIVE_PLUS_CLOSED";
        }
        boolean acctInconsistent = false;
        if (totalAccts != null && activeAccts != null && activeAccts > totalAccts) {
            warnings.add("Active/open accounts (" + activeAccts + ") exceed total accounts (" + totalAccts + "); requires review.");
            activeAccts = null;
            acctInconsistent = true;
        }

        List<String> paragraphs = new ArrayList<>();
        // Paragraph 1: Score / Rank + Report Date + Report/Order/Ref Number
        String leadPara = buildLeadParagraph(spec, score, printedDate, reportRef, warnings);
        paragraphs.add(leadPara);

        // Paragraph 2: Account counts (-XX-) + Total current outstanding (Rs.X,XX,XXX/-)
        if (facts != null) {
            String acctPara = templateRegistry.formatAccountParagraph(
                    spec.bureau(),
                    totalAccts,
                    activeAccts,
                    facts.outstandingAmount(),
                    facts.amountUnit()
            );
            if (proprietorCrif && totalAccts != null && activeAccts != null) {
                String balance = currencyFormatter.formatProposalRupees(facts.outstandingAmount(), facts.amountUnit());
                acctPara = "There is a total " + templateRegistry.formatAccountCount(totalAccts)
                        + " accounts reported out of which " + templateRegistry.formatAccountCount(activeAccts)
                        + " accounts are in active status" + (balance == null ? "." : " with total current outstanding of " + balance + ".");
            }
            if (acctPara != null && !acctPara.isBlank()) {
                paragraphs.add(acctPara);
            }
            // Paragraph 3: Overdue summary + adverse disclosures
            String overduePara = overdueSummaryGenerator.generate(facts);
            if (overduePara != null && !overduePara.isBlank()) {
                paragraphs.add(overduePara);
            }
        } else {
            warnings.add("Structured account/overdue table details unavailable for " + spec.summaryFieldCode() + ".");
        }

        String fullText = String.join("\n\n", paragraphs).trim();
        if (proprietorCrif && (facts == null || score == null || parsedDate == null || reportRef == null
                || totalAccts == null || activeAccts == null || facts.outstandingAmount() == null
                || facts.currentOverdue() == null || (facts.historicalOverdue() == null
                && !Boolean.TRUE.equals(facts.historicalOverdueDetected()) && !Boolean.TRUE.equals(facts.historicalOverdueVerifiedAbsent())))) {
            fullText = "Partial summary — " + fullText;
            warnings.add("The selected personal CRIF report does not establish every required fact.");
        }
        List<String> textErrors = validator.validateGeneratedText(spec.summaryFieldCode(), fullText);
        warnings.addAll(textErrors);

        Map<String, String> supportingFacts = new LinkedHashMap<>();
        putIfPresent(supportingFacts, "Subject", subjectName);
        putIfPresent(supportingFacts, "Report Date", printedDate);
        putIfPresent(supportingFacts, "Score / Rank", score);
        if (facts != null) {
            putIfPresent(supportingFacts, "Report Reference", reportRef);
            if (totalAccts != null) supportingFacts.put("Total Accounts", templateRegistry.formatAccountCount(totalAccts));
            if (activeAccts != null) supportingFacts.put("Active / Open Accounts", templateRegistry.formatAccountCount(activeAccts));
            if (facts.closedAccounts() != null) supportingFacts.put("Closed Accounts", templateRegistry.formatAccountCount(facts.closedAccounts()));
            if (facts.overdueAccountsCount() != null) supportingFacts.put("Overdue Accounts", String.valueOf(facts.overdueAccountsCount()));
            putIfPresent(supportingFacts, "Sanctioned Amount", currencyFormatter.formatProposalRupees(facts.sanctionedAmount(), facts.amountUnit()));
            putIfPresent(supportingFacts, "Credit Limit", currencyFormatter.formatProposalRupees(facts.creditLimit(), facts.amountUnit()));
            putIfPresent(supportingFacts, "Outstanding Balance", currencyFormatter.formatProposalRupees(facts.outstandingAmount(), facts.amountUnit()));
            putIfPresent(supportingFacts, "Current Overdue", currencyFormatter.formatProposalRupees(facts.currentOverdue(), facts.amountUnit()));
            if (facts.writtenOffAccounts() != null && facts.writtenOffAccounts() > 0) supportingFacts.put("Written-off Accounts", String.valueOf(facts.writtenOffAccounts()));
            if (facts.settledAccounts() != null && facts.settledAccounts() > 0) supportingFacts.put("Settled Accounts", String.valueOf(facts.settledAccounts()));
            if (facts.maxDpd() != null && facts.maxDpd() > 0) supportingFacts.put("Max DPD", facts.maxDpd() + " days");
            if (facts.enquiriesCount() != null) supportingFacts.put("Credit Enquiries", String.valueOf(facts.enquiriesCount()));
            if (facts.amountUnit() != null) supportingFacts.put("Reported Unit", facts.amountUnit());
        }

        Set<String> srcDocs = new LinkedHashSet<>();
        Set<Integer> pages = new LinkedHashSet<>();
        List<List<Double>> bboxes = new ArrayList<>();
        collectFieldEvidence(subjField, srcDocs, pages, bboxes);
        collectFieldEvidence(scoreField, srcDocs, pages, bboxes);
        collectFieldEvidence(dateField, srcDocs, pages, bboxes);
        if (facts != null) {
            if (facts.sourceDocument() != null && !facts.sourceDocument().isBlank()) {
                int idx = facts.sourceDocument().indexOf(" [GST:");
                srcDocs.add(idx > 0 ? facts.sourceDocument().substring(0, idx) : facts.sourceDocument());
            }
            if (facts.pageNumbers() != null) pages.addAll(facts.pageNumbers());
        }
        List<String> rawEvidence = facts != null && facts.rawEvidence() != null ? facts.rawEvidence() : List.of();

        int presentEssential = (subjectName != null ? 1 : 0) + (score != null ? 1 : 0) + (printedDate != null ? 1 : 0);
        int optionalFacts = facts != null ? ((activeAccts != null ? 1 : 0) + (facts.outstandingAmount() != null ? 1 : 0)) : 0;
        double completeness = (presentEssential + 0.5 * optionalFacts) / 4.0;

        boolean specialNonNumericPersonal = "PERSONAL".equals(spec.reportScope())
                && score != null && !score.matches("[3-8][0-9]{2}|900");
        boolean essentialMissing = subjectName == null || score == null || printedDate == null || specialNonNumericPersonal;
        boolean needsReview = hasUpstreamConflictOrInvalid || essentialMissing || acctInconsistent
                || !textErrors.isEmpty() || !warnings.isEmpty();

        String status = (hasUpstreamConflictOrInvalid || acctInconsistent || !textErrors.isEmpty() || essentialMissing)
                ? "REVIEW_REQUIRED"
                : "GENERATED";
        String valStatus = (!textErrors.isEmpty() || hasUpstreamConflictOrInvalid || acctInconsistent || essentialMissing)
                ? "NEEDS_REVIEW"
                : "VALIDATED";
        String verStatus = needsReview ? "CONFIRMATION_REQUIRED" : "PENDING_REVIEW";

        List<String> deps = List.of(spec.subjectFieldCode(), spec.scoreFieldCode(), spec.dateFieldCode());
        SummaryEvidence ev = buildEvidence(
                spec,
                fullText,
                List.copyOf(srcDocs),
                List.copyOf(pages),
                supportingFacts,
                rawEvidence,
                bboxes,
                valStatus,
                0.0,
                warnings,
                calcMethod
        );
        ev.setSourceFieldDependencies(deps);
        double conf = validator.calculateSummaryConfidence(session, ev, deps, selected.identityVerified() || "COMMERCIAL".equals(spec.reportScope()), completeness);
        ev.setConfidenceScore(conf);

        return new Outcome(fullText, status, valStatus, verStatus, ev, warnings);
    }

    private String buildLeadParagraph(Spec spec, String score, String date, String refNo, List<String> warnings) {
        StringBuilder sb = new StringBuilder("Having ");
        switch (spec.summaryFieldCode()) {
            case "FCBRIEF'" -> {
                String cmrNum = templateRegistry.extractCmrRankNumber(score);
                if (cmrNum != null) {
                    sb.append("CIBIL MSME Rank of CMR ").append(cmrNum);
                } else if (score != null) {
                    sb.append("Commercial CIBIL Score of ").append(score);
                } else {
                    sb.append("Commercial CIBIL Report");
                    warnings.add("CIBIL MSME Rank missing for FCBRIEF'.");
                }
                sb.append(" as per CIBIL Report");
                if (date != null) sb.append(" dated ").append(date);
                else warnings.add("Report date missing for FCBRIEF'.");
                if (refNo != null) sb.append(" vide report no. ").append(refNo);
            }
            case "FCRIFBRIEF'" -> {
                if (score != null) {
                    sb.append("CRIF score of ").append(score);
                } else {
                    sb.append("Commercial CRIF profile");
                    warnings.add("Commercial CRIF score missing for FCRIFBRIEF'.");
                }
                sb.append(" as per report");
                if (date != null) sb.append(" dated ").append(date);
                else warnings.add("Report date missing for FCRIFBRIEF'.");
                if (refNo != null) sb.append(" vide ref no. ").append(refNo);
            }
            case "PCIBILBRIEF'" -> {
                if (score != null && score.matches("[3-8][0-9]{2}|900")) {
                    sb.append("CIBIL Score of ").append(score);
                } else if (score != null) {
                    sb.append("CIBIL score status of ").append(score);
                    warnings.add("Non-numeric personal CIBIL status (" + score + ") requires employee review.");
                } else {
                    sb.append("personal CIBIL profile");
                    warnings.add("Personal CIBIL score missing for PCIBILBRIEF'.");
                }
                sb.append(" as per CIBIL Report");
                if (date != null) sb.append(" dated ").append(date);
                else warnings.add("Report date missing for PCIBILBRIEF'.");
                if (refNo != null) sb.append(" vide order no. ").append(refNo);
            }
            case "PCRIFBRIEF'" -> {
                if (score != null && score.matches("[3-8][0-9]{2}|900")) {
                    sb.append("CRIF score of ").append(score);
                } else if (score != null) {
                    sb.append("CRIF score status of ").append(score);
                    warnings.add("Non-numeric personal CRIF status (" + score + ") requires employee review.");
                } else {
                    sb.append("personal CRIF profile");
                    warnings.add("Personal CRIF score missing for PCRIFBRIEF'.");
                }
                sb.append(" as per report");
                if (date != null) sb.append(" dated ").append(date);
                else warnings.add("Report date missing for PCRIFBRIEF'.");
                if (refNo != null) sb.append(" vide ref no.").append(refNo);
            }
            default -> {
                sb.append("credit profile");
            }
        }
        return sb.append(".").toString();
    }

    private String resolveReportDate(
            ProcessingSession session,
            Spec spec,
            ExtractedField dateField,
            CreditReportFactsDto facts,
            List<String> warnings
    ) {
        if (spec.useOriginalPersonalCrifDate()) {
            String printed = firstNonBlank(session.getOriginalPersonalCrifDate(), facts != null ? facts.reportDate() : null);
            String fieldDate = valueOf(dateField);
            if (printed != null && fieldDate != null && !printed.equals(fieldDate)) {
                warnings.add("Printed Personal CRIF date (" + printed + ") differs from configured PCRIFDATE' ("
                        + fieldDate + "); summary uses printed CRIF date pending employee review.");
            }
            return firstNonBlank(printed, fieldDate);
        }
        if ("PCIBIL'".equals(spec.scoreFieldCode())) {
            return firstNonBlank(session.getOriginalPersonalCibilDate(), valueOf(dateField), facts != null ? facts.reportDate() : null);
        }
        return firstNonBlank(valueOf(dateField), facts != null ? facts.reportDate() : null);
    }

    private String describeMetric(String summaryCode, String score) {
        return switch (summaryCode) {
            case "FCBRIEF'" -> templateRegistry.describeCommercialCibilMetric(score);
            case "FCRIFBRIEF'" -> templateRegistry.describeCommercialCrifMetric(score);
            case "PCIBILBRIEF'" -> templateRegistry.describePersonalCibilMetric(score);
            case "PCRIFBRIEF'" -> templateRegistry.describePersonalCrifMetric(score);
            default -> score;
        };
    }

    private void collectFieldEvidence(ExtractedField field, Set<String> docs, Set<Integer> pages, List<List<Double>> bboxes) {
        if (field == null || field.getCandidates() == null || field.getCandidates().isEmpty()) return;
        FieldCandidate primary = field.getCandidates().get(0);
        SourceEvidence ev = primary.getEvidence();
        if (ev == null) return;
        if (ev.documentName() != null && !ev.documentName().isBlank()) docs.add(ev.documentName());
        if (ev.pageNumber() != null) pages.add(ev.pageNumber());
        if (ev.boundingBox() != null && ev.boundingBox().size() == 4) bboxes.add(ev.boundingBox());
    }

    private SummaryEvidence buildEvidence(
            Spec spec,
            String text,
            List<String> docs,
            List<Integer> pages,
            Map<String, String> supportingFacts,
            List<String> rawEvidence,
            List<List<Double>> bboxes,
            String valStatus,
            double conf,
            List<String> warnings,
            String calculationMethod
    ) {
        SummaryEvidence se = new SummaryEvidence();
        se.setFieldCode(spec.summaryFieldCode());
        se.setGeneratedText(text);
        se.setSourceDocuments(docs);
        se.setSourcePageNumbers(pages);
        se.setSupportingFacts(supportingFacts);
        se.setRawEvidence(rawEvidence);
        se.setBoundingBoxes(bboxes);
        se.setValidationStatus(valStatus);
        se.setTemplateVersion(SummaryTemplateRegistry.TEMPLATE_VERSION);
        se.setGeneratedAt(Instant.now().toString());
        se.setConfidenceScore(conf);
        se.setCalculationMethod(calculationMethod);
        se.setDataOrigin("OCR_EXTRACTED");
        se.setWarnings(warnings);
        return se;
    }

    private boolean isBlockedSource(ExtractedField ef) {
        if (ef == null) return false;
        return "CONFLICT_PENDING".equals(ef.getStatus())
                || "INVALID".equals(ef.getValidationStatus())
                || "AMBIGUOUS".equals(ef.getStatus());
    }

    private String valueOf(ExtractedField ef) {
        if (ef == null || ef.getValue() == null || ef.getValue().isBlank()) return null;
        return ef.getValue().trim();
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private void putIfPresent(Map<String, String> map, String key, String val) {
        if (val != null && !val.isBlank()) {
            map.put(key, val);
        }
    }
}

