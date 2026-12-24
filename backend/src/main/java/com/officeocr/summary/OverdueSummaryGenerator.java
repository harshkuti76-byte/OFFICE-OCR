package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Reusable Phase 6 overdue & adverse disclosure narrative generator.
 * Never defaults missing overdue figures to zero and never generates lending approval/rejection opinions.
 */
@Component
public class OverdueSummaryGenerator {

    private static final Pattern HEADER_NOISE_RE = Pattern.compile(
            "(?i)(?:days\\s+past\\s+due|upto\\s+\\d+\\s+months|\\(ac\\)|\\(dpd\\)|\\(opo\\)|payment\\s+history\\s+grid)"
    );

    private final IndianCurrencyFormatter currencyFormatter;

    public OverdueSummaryGenerator(IndianCurrencyFormatter currencyFormatter) {
        this.currencyFormatter = currencyFormatter;
    }

    public String generate(CreditReportFactsDto facts) {
        if (facts == null) {
            return "Overdue details could not be verified from the available report.";
        }
        String unit = facts.amountUnit();
        BigDecimal curOverdue = currencyFormatter.parseAmount(facts.currentOverdue(), unit);
        boolean hasCurrentOverdue = curOverdue != null && curOverdue.compareTo(BigDecimal.ZERO) > 0;
        boolean explicitZeroCurrent = curOverdue != null && curOverdue.compareTo(BigDecimal.ZERO) == 0;

        boolean hasHistorical = Boolean.TRUE.equals(facts.historicalOverdueDetected())
                || currencyFormatter.isPositiveAmount(facts.historicalOverdue(), unit)
                || (facts.maxDpd() != null && facts.maxDpd() > 0)
                || (facts.writtenOffAccounts() != null && facts.writtenOffAccounts() > 0)
                || (facts.settledAccounts() != null && facts.settledAccounts() > 0);
        boolean historicalAbsentVerified = !hasHistorical && Boolean.TRUE.equals(facts.historicalOverdueVerifiedAbsent());

        List<String> clauses = new ArrayList<>();
        if (explicitZeroCurrent && historicalAbsentVerified) {
            clauses.add("No overdue reported at present and in the past.");
        } else if (hasCurrentOverdue) {
            String base = "Current overdue amount of " + currencyFormatter.formatProposalRupees(curOverdue) + " is reported.";
            if (facts.overdueAccountsCount() != null && facts.overdueAccountsCount() > 0) {
                base = "Current overdue amount of " + currencyFormatter.formatProposalRupees(curOverdue)
                        + " is reported across " + facts.overdueAccountsCount()
                        + (facts.overdueAccountsCount() == 1 ? " overdue account." : " overdue accounts.");
            }
            clauses.add(base);
            if (hasHistorical) {
                clauses.add("Overdue has been reported in the past.");
            }
        } else if (explicitZeroCurrent && hasHistorical) {
            clauses.add("No current overdue reported. Overdue has been reported in the past.");
        } else if (hasHistorical) {
            clauses.add("Overdue has been reported in the past.");
        } else if (explicitZeroCurrent) {
            clauses.add("No current overdue reported. Historical overdue details are unavailable.");
        } else if (facts.overdueAccountsCount() != null && facts.overdueAccountsCount() > 0) {
            clauses.add(facts.overdueAccountsCount()
                    + (facts.overdueAccountsCount() == 1 ? " overdue account is reported." : " overdue accounts are reported."));
        } else {
            clauses.add("Overdue details could not be verified from the available report.");
        }

        List<String> adverseClauses = collectAdverseDisclosures(facts);
        if (!adverseClauses.isEmpty()) {
            clauses.add("Adverse observations recorded in the report include " + String.join("; ", adverseClauses) + ".");
        }
        if (facts.maxDpd() != null && facts.maxDpd() > 0) {
            clauses.add("Maximum days past due (DPD) observed in payment history is " + facts.maxDpd() + " days.");
        }
        return String.join(" ", clauses).replaceAll("\\s+", " ").trim();
    }

    public List<String> collectAdverseDisclosures(CreditReportFactsDto facts) {
        List<String> adverseClauses = new ArrayList<>();
        if (facts == null) return adverseClauses;

        if (facts.writtenOffAccounts() != null && facts.writtenOffAccounts() > 0) {
            adverseClauses.add(facts.writtenOffAccounts() + (facts.writtenOffAccounts() == 1 ? " written-off account" : " written-off accounts"));
        }
        if (facts.settledAccounts() != null && facts.settledAccounts() > 0) {
            adverseClauses.add(facts.settledAccounts() + (facts.settledAccounts() == 1 ? " settled account" : " settled accounts"));
        }
        if (facts.suitFiledStatus() != null && !facts.suitFiledStatus().isBlank() && !isHeaderNoise(facts.suitFiledStatus())) {
            adverseClauses.add("suit-filed status: " + facts.suitFiledStatus().trim());
        }
        if (facts.wilfulDefaultStatus() != null && !facts.wilfulDefaultStatus().isBlank() && !isHeaderNoise(facts.wilfulDefaultStatus())) {
            adverseClauses.add("wilful default indicator: " + facts.wilfulDefaultStatus().trim());
        }
        if (facts.assetClassification() != null && !facts.assetClassification().isBlank()
                && !facts.assetClassification().equalsIgnoreCase("Standard")
                && !facts.assetClassification().equalsIgnoreCase("STD")
                && !isHeaderNoise(facts.assetClassification())) {
            adverseClauses.add("asset classification: " + facts.assetClassification().trim());
        }
        if (facts.adverseStatuses() != null) {
            for (String adv : facts.adverseStatuses()) {
                if (adv == null || adv.isBlank() || isHeaderNoise(adv)) continue;
                String low = adv.toLowerCase(Locale.ROOT).trim();
                boolean alreadyMentioned = adverseClauses.stream().anyMatch(c -> c.toLowerCase(Locale.ROOT).contains(low));
                if (!alreadyMentioned && !low.equals("standard") && !low.equals("std") && !low.equals("regular") && !low.equals("nil")) {
                    adverseClauses.add(adv.trim());
                }
            }
        }
        return adverseClauses;
    }

    private boolean isHeaderNoise(String raw) {
        return raw != null && HEADER_NOISE_RE.matcher(raw).find();
    }
}

