package com.officeocr.summary;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Exact BigDecimal parsing and Indian grouping formatting (12,75,450 / 1,50,000.50).
 * Never turns missing/blank values into zero.
 */
@Component
public class IndianCurrencyFormatter {

    private static final Pattern NUM_UNIT_RE = Pattern.compile(
            "(?i)(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*(lakhs?|lacs?|crores?|cr\\.?|thousands?|'000)?"
    );

    public BigDecimal parseAmount(String raw, String defaultUnit) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()
                || trimmed.equalsIgnoreCase("NA")
                || trimmed.equalsIgnoreCase("N/A")
                || trimmed.equalsIgnoreCase("NIL")
                || trimmed.equals("-")) {
            return null;
        }
        Matcher m = NUM_UNIT_RE.matcher(trimmed);
        if (!m.find()) {
            return null;
        }
        String digits = m.group(1).replace(",", "");
        BigDecimal value;
        try {
            value = new BigDecimal(digits);
        } catch (NumberFormatException ex) {
            return null;
        }
        String explicitUnit = m.group(2) != null ? m.group(2).toLowerCase(Locale.ROOT) : "";
        String unit = !explicitUnit.isEmpty()
                ? explicitUnit
                : (defaultUnit != null ? defaultUnit.toLowerCase(Locale.ROOT) : "inr");

        if (unit.contains("lakh") || unit.contains("lac")) {
            value = value.multiply(new BigDecimal("100000"));
        } else if (unit.contains("crore") || unit.equals("cr") || unit.equals("cr.")) {
            value = value.multiply(new BigDecimal("10000000"));
        } else if (unit.contains("thousand") || unit.contains("'000")) {
            value = value.multiply(new BigDecimal("1000"));
        }
        return value;
    }

    public String formatRupees(String raw, String defaultUnit) {
        BigDecimal amount = parseAmount(raw, defaultUnit);
        return amount == null ? null : formatIndianNumber(amount);
    }

    public String formatRupeesWithRs(String raw, String defaultUnit) {
        String num = formatRupees(raw, defaultUnit);
        return num == null ? null : "Rs. " + num;
    }

    public String formatProposalRupees(String raw, String defaultUnit) {
        String num = formatRupees(raw, defaultUnit);
        return num == null ? null : "Rs." + num + "/-";
    }

    public String formatProposalRupees(BigDecimal value) {
        String num = formatIndianNumber(value);
        return num == null ? null : "Rs." + num + "/-";
    }

    public boolean isExplicitZero(String raw, String defaultUnit) {
        BigDecimal val = parseAmount(raw, defaultUnit);
        return val != null && val.compareTo(BigDecimal.ZERO) == 0;
    }

    public boolean isPositiveAmount(String raw, String defaultUnit) {
        BigDecimal val = parseAmount(raw, defaultUnit);
        return val != null && val.compareTo(BigDecimal.ZERO) > 0;
    }

    public String formatIndianNumber(BigDecimal value) {
        if (value == null) return null;
        BigDecimal scaled = value.stripTrailingZeros();
        boolean hasFraction = scaled.scale() > 0;
        BigDecimal rounded = hasFraction
                ? value.setScale(2, RoundingMode.HALF_UP)
                : value.setScale(0, RoundingMode.HALF_UP);
        String plain = rounded.toPlainString();
        boolean neg = plain.startsWith("-");
        if (neg) plain = plain.substring(1);

        int dotIdx = plain.indexOf('.');
        String intPart = dotIdx >= 0 ? plain.substring(0, dotIdx) : plain;
        String fracPart = dotIdx >= 0 ? plain.substring(dotIdx) : "";

        String grouped = groupIndianDigits(intPart);
        return (neg ? "-" : "") + grouped + fracPart;
    }

    private String groupIndianDigits(String digits) {
        if (digits.length() <= 3) return digits;
        String lastThree = digits.substring(digits.length() - 3);
        String rest = digits.substring(0, digits.length() - 3);
        StringBuilder sb = new StringBuilder();
        while (rest.length() > 2) {
            sb.insert(0, "," + rest.substring(rest.length() - 2));
            rest = rest.substring(0, rest.length() - 2);
        }
        return rest + sb + "," + lastThree;
    }
}

