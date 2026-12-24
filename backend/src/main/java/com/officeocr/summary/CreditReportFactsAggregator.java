package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import com.officeocr.entity.ExtractedField;
import com.officeocr.entity.ProcessingSession;
import com.officeocr.extraction.FieldNormalizationService;
import com.officeocr.extraction.FirmIdentityService;
import com.officeocr.extraction.ProprietorIdentityService;
import com.officeocr.extraction.ProprietorIdentityService.MatchStatus;
import com.officeocr.extraction.ProprietorIdentityService.ProprietorIdentity;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Isolates commercial vs personal credit report facts, verifies proprietor identity on personal reports,
 * deduplicates identical snapshots, and selects the latest valid dated snapshot when multiple reports exist.
 */
@Component
public class CreditReportFactsAggregator {

    public record SelectedCreditReport(
            CreditReportFactsDto primaryReport,
            List<CreditReportFactsDto> allValidCandidates,
            boolean identityVerified,
            List<String> warnings
    ) {}

    private final FieldNormalizationService normalizationService;
    private final FirmIdentityService firmIdentityService;
    private final ProprietorIdentityService proprietorIdentityService;

    public CreditReportFactsAggregator(
            FieldNormalizationService normalizationService,
            FirmIdentityService firmIdentityService,
            ProprietorIdentityService proprietorIdentityService
    ) {
        this.normalizationService = normalizationService;
        this.firmIdentityService = firmIdentityService;
        this.proprietorIdentityService = proprietorIdentityService;
    }

    public SelectedCreditReport selectForBureau(ProcessingSession session, String bureau, String reportScope) {
        List<String> warnings = new ArrayList<>();
        if (session == null || session.getCreditReportFacts() == null || session.getCreditReportFacts().isEmpty()) {
            return new SelectedCreditReport(null, List.of(), false, warnings);
        }

        ProprietorIdentity propIdentity = buildCurrentProprietorIdentity(session);
        List<CreditReportFactsDto> eligible = new ArrayList<>();
        Set<String> seenSnapshots = new LinkedHashSet<>();

        for (CreditReportFactsDto fact : session.getCreditReportFacts()) {
            if (fact == null) continue;
            if (!bureau.equalsIgnoreCase(fact.bureau()) || !reportScope.equalsIgnoreCase(fact.reportScope())) {
                continue;
            }

            if ("PERSONAL".equalsIgnoreCase(reportScope)) {
                var idMatch = proprietorIdentityService.verifyPersonalCreditReport(propIdentity, null, fact);
                if (idMatch.status() == MatchStatus.MISMATCH || idMatch.status() == MatchStatus.COMMERCIAL_SCOPE) {
                    warnings.add("Excluded " + bureau + " personal report (" + safeDocName(fact.sourceDocument()) + "): " + idMatch.reason());
                    continue;
                }
                if (idMatch.status() == MatchStatus.UNVERIFIED && hasProprietorBaseline(propIdentity)) {
                    warnings.add("Excluded unverified " + bureau + " personal report (" + safeDocName(fact.sourceDocument()) + "): lacked matching proprietor name/PAN");
                    continue;
                }
            } else {
                // Commercial report guard: verify firm name match when both firm name and report subject exist
                String resolvedFirm = session.getFirmNameResolved();
                if (resolvedFirm != null && !resolvedFirm.isBlank()
                        && fact.subjectName() != null && !fact.subjectName().isBlank()
                        && !firmIdentityService.firmNamesEquivalent(resolvedFirm, fact.subjectName())) {
                    // Reject report clearly belonging to an unrelated firm or individual if name tokens share zero overlap
                    if (!tokensOverlap(resolvedFirm, fact.subjectName())) {
                        warnings.add("Excluded commercial " + bureau + " report (" + safeDocName(fact.sourceDocument())
                                + "): subject '" + fact.subjectName() + "' differs from firm '" + resolvedFirm + "'");
                        continue;
                    }
                }
            }

            String snapshotKey = buildSnapshotKey(fact);
            if (!seenSnapshots.add(snapshotKey)) {
                // Duplicate file / repeated snapshot (e.g. same PDF and HTML report) — ignore duplicate rather than summing
                continue;
            }
            // Also deduplicate cross-format PDF + HTML reports matching (bureau, scope, non-empty reportReference, reportDate)
            String refKey = buildRefDateKey(fact);
            if (refKey != null) {
                CreditReportFactsDto existingSameRef = eligible.stream()
                        .filter(e -> refKey.equals(buildRefDateKey(e)))
                        .findFirst()
                        .orElse(null);
                if (existingSameRef != null) {
                    boolean conflicts = !Objects.equals(existingSameRef.scoreOrRank(), fact.scoreOrRank())
                            || !Objects.equals(existingSameRef.outstandingAmount(), fact.outstandingAmount());
                    if (conflicts) {
                        warnings.add("Conflicting values between duplicate " + bureau + " reports ("
                                + safeDocName(existingSameRef.sourceDocument()) + " vs " + safeDocName(fact.sourceDocument())
                                + ") sharing reference " + fact.reportReference() + "; employee review required.");
                    } else {
                        // Prefer whichever record has more populated structured facts
                        if (completenessScore(fact) > completenessScore(existingSameRef)) {
                            eligible.remove(existingSameRef);
                            eligible.add(fact);
                        }
                        continue;
                    }
                }
            }
            eligible.add(fact);
        }

        if (eligible.isEmpty()) {
            return new SelectedCreditReport(null, List.of(), false, warnings);
        }

        eligible.sort(Comparator
                .comparing((CreditReportFactsDto f) -> parseReportDate(f.reportDate()), Comparator.nullsFirst(Comparator.naturalOrder()))
                .reversed()
                .thenComparingInt(f -> completenessScore(f) * -1));

        CreditReportFactsDto primary = eligible.get(0);
        if (eligible.size() > 1) {
            warnings.add("Multiple " + reportScope.toLowerCase(Locale.ROOT) + " " + bureau
                    + " reports found (" + eligible.size() + "); selected latest snapshot dated "
                    + Objects.toString(primary.reportDate(), "unknown date") + " from " + safeDocName(primary.sourceDocument()));
        }

        boolean idVerified = "COMMERCIAL".equalsIgnoreCase(reportScope)
                ? session.isFirmIdentityVerified() || primary.subjectName() != null
                : (propIdentity.fullName() != null && proprietorIdentityService.verifyPersonalCreditReport(propIdentity, null, primary).status() == MatchStatus.MATCHED);

        return new SelectedCreditReport(primary, List.copyOf(eligible), idVerified, warnings);
    }

    private ProprietorIdentity buildCurrentProprietorIdentity(ProcessingSession session) {
        String name = fieldVal(session, "PROPNAME'");
        if (name == null) name = session.getProprietorNameResolved();
        String father = fieldVal(session, "PROPFANAME'");
        if (father == null) father = session.getProprietorFatherNameResolved();
        String pan = fieldVal(session, "PROPPAN'");
        if (pan == null) pan = session.getProprietorPanResolved();
        String dobStr = fieldVal(session, "PROPDOB'");
        if (dobStr == null) dobStr = session.getProprietorDobResolved();
        LocalDate dob = dobStr != null ? normalizationService.parseUnambiguousDate(dobStr) : null;
        return new ProprietorIdentity(name, father, pan, dob, null, fieldVal(session, "PROPADD'"),
                session.isFirmIdentityVerified(), true, null, List.of());
    }

    private boolean hasProprietorBaseline(ProprietorIdentity p) {
        return p != null && ((p.fullName() != null && !p.fullName().isBlank()) || (p.pan() != null && !p.pan().isBlank()));
    }

    private LocalDate parseReportDate(String rawDate) {
        return rawDate == null ? null : normalizationService.parseUnambiguousDate(rawDate);
    }

    private int completenessScore(CreditReportFactsDto f) {
        int s = 0;
        if (f.scoreOrRank() != null) s += 3;
        if (f.reportDate() != null) s += 2;
        if (f.activeAccounts() != null) s += 2;
        if (f.outstandingAmount() != null) s += 2;
        if (f.currentOverdue() != null) s += 1;
        return s;
    }

    private String buildSnapshotKey(CreditReportFactsDto f) {
        return String.join("|",
                Objects.toString(f.bureau(), ""),
                Objects.toString(f.reportScope(), ""),
                normalizationService.normalizeWhitespace(Objects.toString(f.subjectName(), "")).toUpperCase(Locale.ROOT),
                Objects.toString(parseReportDate(f.reportDate()), Objects.toString(f.reportDate(), "")),
                Objects.toString(f.reportReference(), ""),
                Objects.toString(f.scoreOrRank(), ""),
                Objects.toString(f.outstandingAmount(), "")
        );
    }

    private String buildRefDateKey(CreditReportFactsDto f) {
        if (f.reportReference() == null || f.reportReference().isBlank()) return null;
        String datePart = Objects.toString(parseReportDate(f.reportDate()), Objects.toString(f.reportDate(), "")).trim();
        if (datePart.isEmpty()) return null;
        return String.join("|",
                Objects.toString(f.bureau(), "").toUpperCase(Locale.ROOT),
                Objects.toString(f.reportScope(), "").toUpperCase(Locale.ROOT),
                f.reportReference().trim().toUpperCase(Locale.ROOT),
                datePart
        );
    }

    private boolean tokensOverlap(String a, String b) {
        String[] ta = a.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").trim().split("\\s+");
        String[] tb = b.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9 ]", " ").trim().split("\\s+");
        for (String x : ta) {
            if (x.length() < 3) continue;
            for (String y : tb) {
                if (x.equals(y)) return true;
            }
        }
        return false;
    }

    private String fieldVal(ProcessingSession session, String code) {
        ExtractedField ef = session.getFields().get(code);
        return (ef != null && ef.getValue() != null && !ef.getValue().isBlank()) ? ef.getValue().trim() : null;
    }

    private String safeDocName(String src) {
        if (src == null || src.isBlank()) return "unknown";
        int idx = src.indexOf(" [GST:");
        return idx > 0 ? src.substring(0, idx) : src;
    }
}

