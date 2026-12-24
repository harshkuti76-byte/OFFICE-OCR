package com.officeocr.summary;

import com.officeocr.dto.InternalOcrDtos.CreditReportFactsDto;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Deterministic, template-driven banking proposal summary formatting helpers for Phase 6.
 * Supports -XX- account formatting, Rs.XX,XX,XXX/- Indian currency formatting, DD/MM/YYYY and
 * ordinal dates (1st April 2010), singular/plural grammar, and M/s prefix normalization.
 */
@Component
public class SummaryTemplateRegistry {

    public static final String TEMPLATE_VERSION = "phase6-banking-v2";
    private static final Pattern MS_PREFIX_RE = Pattern.compile("^(?i)m\\s*/?\\s*s\\.?\\s+");
    private static final Pattern CMR_RE = Pattern.compile("(?i)^CMR[-\\s]?(\\d+)$");
    private static final DateTimeFormatter PROPOSAL_DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    private final IndianCurrencyFormatter currencyFormatter;

    public SummaryTemplateRegistry(IndianCurrencyFormatter currencyFormatter) {
        this.currencyFormatter = currencyFormatter;
    }

    public String formatFirmTitle(String firmName) {
        if (firmName == null || firmName.isBlank()) return null;
        String clean = MS_PREFIX_RE.matcher(firmName.trim()).replaceFirst("").trim();
        return "M/s " + clean;
    }

    public String pluralize(int count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }

    public String formatAccountCount(int count) {
        return String.format(Locale.ROOT, "-%02d-", Math.max(0, count));
    }

    public String formatProposalDate(LocalDate date) {
        return date == null ? null : date.format(PROPOSAL_DATE_FMT);
    }

    public String formatOrdinalLongDate(LocalDate date) {
        if (date == null) return null;
        int day = date.getDayOfMonth();
        String suffix;
        if (day >= 11 && day <= 13) {
            suffix = "th";
        } else {
            suffix = switch (day % 10) {
                case 1 -> "st";
                case 2 -> "nd";
                case 3 -> "rd";
                default -> "th";
            };
        }
        String month = date.format(DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH));
        return day + suffix + " " + month + " " + date.getYear();
    }

    public String extractCmrRankNumber(String scoreOrRank) {
        if (scoreOrRank == null || scoreOrRank.isBlank()) return null;
        Matcher m = CMR_RE.matcher(scoreOrRank.trim());
        return m.find() ? m.group(1) : null;
    }

    public String formatAccountParagraph(
            String bureau,
            Integer totalAccounts,
            Integer activeOrOpenAccounts,
            String outstandingRaw,
            String amountUnit
    ) {
        String outRs = currencyFormatter.formatProposalRupees(outstandingRaw, amountUnit);
        boolean isCibil = "CIBIL".equalsIgnoreCase(bureau);

        if (totalAccounts != null && activeOrOpenAccounts != null) {
            String totalStr = formatAccountCount(totalAccounts);
            String activeStr = formatAccountCount(activeOrOpenAccounts);
            String totalNoun = totalAccounts == 1 ? "account" : "accounts";
            String activeVerb = activeOrOpenAccounts == 1 ? "account is" : "accounts are";
            if (isCibil) {
                StringBuilder sb = new StringBuilder();
                sb.append("There is a total of ").append(totalStr).append(" ").append(totalNoun)
                        .append(" reported in the CIBIL out of which ")
                        .append(activeStr).append(" ").append(activeVerb).append(" in open status");
                if (outRs != null) {
                    sb.append(", total current outstanding balance of ").append(outRs);
                }
                return sb.append(".").toString();
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append("There is a total of ").append(totalStr).append(" ").append(totalNoun)
                        .append(" reported out of which ")
                        .append(activeStr).append(" ").append(activeVerb).append(" in active status");
                if (outRs != null) {
                    sb.append(" with total current outstanding of ").append(outRs);
                }
                return sb.append(".").toString();
            }
        }

        if (totalAccounts != null) {
            String totalStr = formatAccountCount(totalAccounts);
            String totalNoun = totalAccounts == 1 ? "account" : "accounts";
            if (isCibil) {
                return "There is a total of " + totalStr + " " + totalNoun + " reported in the CIBIL"
                        + (outRs != null ? ", total current outstanding balance of " + outRs : "") + ".";
            }
            return "There is a total of " + totalStr + " " + totalNoun + " reported"
                    + (outRs != null ? " with total current outstanding of " + outRs : "") + ".";
        }

        if (activeOrOpenAccounts != null) {
            String activeStr = formatAccountCount(activeOrOpenAccounts);
            String verb = activeOrOpenAccounts == 1 ? "is" : "are";
            String noun = activeOrOpenAccounts == 1 ? "account" : "accounts";
            if (isCibil) {
                return "There " + verb + " " + activeStr + " " + noun + " in open status reported in the CIBIL"
                        + (outRs != null ? ", total current outstanding balance of " + outRs : "") + ".";
            }
            return "There " + verb + " " + activeStr + " " + noun + " in active status"
                    + (outRs != null ? " with total current outstanding of " + outRs : "") + ".";
        }

        if (outRs != null) {
            return isCibil
                    ? "Total current outstanding balance reported in CIBIL is " + outRs + "."
                    : "Total current outstanding reported is " + outRs + ".";
        }
        return null;
    }

    public String describeCommercialCibilMetric(String scoreOrRank) {
        if (scoreOrRank == null || scoreOrRank.isBlank()) return null;
        String trimmed = scoreOrRank.trim();
        if (CMR_RE.matcher(trimmed).matches()) {
            return "has a reported CIBIL MSME Rank of " + trimmed.toUpperCase(Locale.ROOT);
        }
        if (trimmed.matches("[3-8][0-9]{2}|900")) {
            return "has a reported Commercial CIBIL Score of " + trimmed;
        }
        return "has a reported Commercial CIBIL status of " + trimmed;
    }

    public String describeCommercialCrifMetric(String score) {
        if (score == null || score.isBlank()) return null;
        String trimmed = score.trim();
        if (CMR_RE.matcher(trimmed).matches()) {
            return "has a reported commercial rank of " + trimmed.toUpperCase(Locale.ROOT);
        }
        if (trimmed.matches("[3-8][0-9]{2}|900")) {
            return "has a reported CRIF score of " + trimmed;
        }
        return "has a reported CRIF status of " + trimmed;
    }

    public String describePersonalCibilMetric(String score) {
        if (score == null || score.isBlank()) return null;
        String trimmed = score.trim();
        if (trimmed.matches("[3-8][0-9]{2}|900")) {
            return "has a CIBIL TransUnion Score of " + trimmed;
        }
        return "has a reported CIBIL TransUnion status of " + trimmed + " (no numeric score assigned)";
    }

    public String describePersonalCrifMetric(String score) {
        if (score == null || score.isBlank()) return null;
        String trimmed = score.trim();
        if (trimmed.matches("[3-8][0-9]{2}|900")) {
            return "has a reported CRIF High Mark Score of " + trimmed;
        }
        return "has a reported CRIF High Mark status of " + trimmed + " (no numeric score assigned)";
    }

    public List<String> buildCreditDetailsClauses(CreditReportFactsDto facts, String facilityNounSingular, String facilityNounPlural) {
        List<String> sentences = new ArrayList<>();
        if (facts == null) return sentences;
        String unit = facts.amountUnit();

        StringBuilder acctSentence = new StringBuilder();
        if (facts.activeAccounts() != null) {
            acctSentence.append("The report reflects ")
                    .append(pluralize(facts.activeAccounts(), "active " + facilityNounSingular, "active " + facilityNounPlural));
            if (facts.closedAccounts() != null && facts.closedAccounts() > 0) {
                acctSentence.append(" and ").append(pluralize(facts.closedAccounts(), "closed account", "closed accounts"));
            }
        } else if (facts.totalAccounts() != null) {
            acctSentence.append("The report reflects ")
                    .append(pluralize(facts.totalAccounts(), facilityNounSingular, facilityNounPlural));
        }

        String outRs = currencyFormatter.formatRupeesWithRs(facts.outstandingAmount(), unit);
        if (outRs != null) {
            if (acctSentence.length() > 0) {
                acctSentence.append(" with a total outstanding balance of ").append(outRs);
            } else {
                acctSentence.append("The report reflects a total outstanding balance of ").append(outRs);
            }
        }
        String sancRs = currencyFormatter.formatRupeesWithRs(facts.sanctionedAmount(), unit);
        String limitRs = currencyFormatter.formatRupeesWithRs(facts.creditLimit(), unit);
        if (sancRs != null) {
            if (acctSentence.length() > 0) {
                acctSentence.append(" against a sanctioned amount of ").append(sancRs);
            } else {
                acctSentence.append("The reported sanctioned amount is ").append(sancRs);
            }
        } else if (limitRs != null) {
            if (acctSentence.length() > 0) {
                acctSentence.append(" against a credit limit of ").append(limitRs);
            } else {
                acctSentence.append("The reported credit limit is ").append(limitRs);
            }
        }
        if (acctSentence.length() > 0) {
            sentences.add(acctSentence.toString().trim() + ".");
        }

        // Security mix only if explicitly available
        if (facts.securedAccounts() != null || facts.unsecuredAccounts() != null) {
            List<String> mix = new ArrayList<>();
            if (facts.securedAccounts() != null) mix.add(facts.securedAccounts() + " secured");
            if (facts.unsecuredAccounts() != null) mix.add(facts.unsecuredAccounts() + " unsecured");
            if (!mix.isEmpty()) {
                sentences.add("Facility composition includes " + String.join(" and ", mix) + " accounts.");
            }
        }

        // Overdue clause — only emit when report explicitly gives a figure
        BigDecimal curOverdue = currencyFormatter.parseAmount(facts.currentOverdue(), unit);
        if (curOverdue != null) {
            String ovRs = currencyFormatter.formatRupeesWithRs(facts.currentOverdue(), unit);
            if (facts.overdueAccountsCount() != null && facts.overdueAccountsCount() > 0) {
                sentences.add("The reported overdue amount is " + ovRs + " across "
                        + pluralize(facts.overdueAccountsCount(), "overdue account", "overdue accounts") + ".");
            } else {
                sentences.add("The reported overdue amount is " + ovRs + ".");
            }
        } else if (facts.overdueAccountsCount() != null && facts.overdueAccountsCount() > 0) {
            sentences.add("The report indicates " + pluralize(facts.overdueAccountsCount(), "overdue account", "overdue accounts") + ".");
        }

        if (currencyFormatter.isPositiveAmount(facts.historicalOverdue(), unit)) {
            sentences.add("Historical overdue exposure of "
                    + currencyFormatter.formatRupeesWithRs(facts.historicalOverdue(), unit) + " is recorded.");
        }

        // Preserve explicit adverse bureau disclosures accurately
        List<String> adverseClauses = new ArrayList<>();
        if (facts.writtenOffAccounts() != null && facts.writtenOffAccounts() > 0) {
            adverseClauses.add(pluralize(facts.writtenOffAccounts(), "written-off account", "written-off accounts"));
        }
        if (facts.settledAccounts() != null && facts.settledAccounts() > 0) {
            adverseClauses.add(pluralize(facts.settledAccounts(), "settled account", "settled accounts"));
        }
        if (facts.suitFiledStatus() != null && !facts.suitFiledStatus().isBlank()) {
            adverseClauses.add("suit-filed status: " + facts.suitFiledStatus());
        }
        if (facts.wilfulDefaultStatus() != null && !facts.wilfulDefaultStatus().isBlank()) {
            adverseClauses.add("wilful default indicator: " + facts.wilfulDefaultStatus());
        }
        if (facts.assetClassification() != null && !facts.assetClassification().isBlank()
                && !facts.assetClassification().equalsIgnoreCase("Standard")
                && !facts.assetClassification().equalsIgnoreCase("STD")) {
            adverseClauses.add("asset classification: " + facts.assetClassification());
        }
        if (facts.adverseStatuses() != null) {
            for (String adv : facts.adverseStatuses()) {
                if (adv == null || adv.isBlank()) continue;
                String low = adv.toLowerCase(Locale.ROOT);
                boolean alreadyMentioned = adverseClauses.stream().anyMatch(c -> c.toLowerCase(Locale.ROOT).contains(low));
                if (!alreadyMentioned && !low.equals("standard") && !low.equals("std") && !low.equals("regular")) {
                    adverseClauses.add(adv.trim());
                }
            }
        }
        if (!adverseClauses.isEmpty()) {
            sentences.add("Adverse observations recorded in the report include " + String.join("; ", adverseClauses) + ".");
        }

        if (facts.maxDpd() != null && facts.maxDpd() > 0) {
            sentences.add("Maximum days past due (DPD) observed in payment history is " + facts.maxDpd() + " days.");
        }
        if (facts.enquiriesCount() != null && facts.enquiriesCount() > 0) {
            sentences.add("Recent credit enquiries recorded: " + facts.enquiriesCount() + ".");
        }
        return sentences;
    }
}

