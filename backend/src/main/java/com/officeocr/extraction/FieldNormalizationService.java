package com.officeocr.extraction;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class FieldNormalizationService {

    private static final Pattern YEAR_ONLY_RE = Pattern.compile("^(?:19|20)\\d{2}$");
    private static final Pattern CMR_RE = Pattern.compile("CMR[-\\s]?((?:10|[1-9]))", Pattern.CASE_INSENSITIVE);
    private static final Pattern AMOUNT_RE = Pattern.compile("([0-9]{1,3}(?:,[0-9]{2,3})+(?:\\.[0-9]+)?|[0-9]+(?:\\.[0-9]+)?)");

    private static DateTimeFormatter ciFormatter(String pattern) {
        return new DateTimeFormatterBuilder()
                .parseCaseInsensitive()
                .appendPattern(pattern)
                .toFormatter(Locale.ENGLISH)
                .withResolverStyle(ResolverStyle.STRICT);
    }

    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("d-M-uuuu").withResolverStyle(ResolverStyle.STRICT),
            ciFormatter("dd-MMM-uuuu"),
            ciFormatter("d-MMM-uuuu"),
            ciFormatter("dd/MMM/uuuu"),
            ciFormatter("d/MMM/uuuu"),
            ciFormatter("d MMM uuuu"),
            ciFormatter("dd MMM uuuu"),
            ciFormatter("d MMMM uuuu")
    );

    public String normalizeWhitespace(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", " ").trim();
    }

    public String normalizeAddress(String raw) {
        if (raw == null) return "";
        return raw.replaceAll("[\\r\\n]+", ", ")
                .replaceAll("\\s*,\\s*", ", ")
                .replaceAll(",{2,}", ",")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public String normalizeIdentifier(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
    }

    public String normalizeEmail(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    public String normalizeMobile(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 14 && digits.startsWith("0091")) return digits.substring(4);
        if (digits.length() == 12 && digits.startsWith("91")) {
            return digits.substring(2);
        }
        return digits;
    }

    public String normalizeCreditScoreOrRank(String raw) {
        String clean = normalizeWhitespace(raw);
        Matcher cmr = CMR_RE.matcher(clean);
        if (cmr.find()) {
            return "CMR-" + cmr.group(1);
        }
        return clean;
    }

    public LocalDate parseUnambiguousDate(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim()
                .replaceAll("\\([^)]*\\)", " ")
                .replaceAll("(?i)(?:T|\\s+)\\d{1,2}:\\d{2}(?::\\d{2})?(?:\\s*(?:AM|PM))?(?:\\s*(?:IST|UTC|GMT|[+-]\\d{2}:?\\d{2}))?$", "")
                .trim();
        if (trimmed.isEmpty() || YEAR_ONLY_RE.matcher(trimmed).matches()) {
            return null;
        }
        for (DateTimeFormatter fmt : DATE_FORMATS) {
            try {
                return LocalDate.parse(trimmed, fmt);
            } catch (DateTimeParseException ignored) {}
        }
        return null;
    }

    public BigDecimal parseIndianAmount(String raw) {
        if (raw == null) return null;
        Matcher m = AMOUNT_RE.matcher(raw.trim());
        if (!m.find()) return null;
        try {
            BigDecimal bd = new BigDecimal(m.group(1).replace(",", ""));
            String lower = raw.toLowerCase(Locale.ROOT);
            if (lower.contains("crore") || lower.matches(".*\\bcr\\b.*")) {
                bd = bd.multiply(new BigDecimal("10000000"));
            } else if (lower.contains("lakh") || lower.contains("lac")) {
                bd = bd.multiply(new BigDecimal("100000"));
            }
            bd = bd.stripTrailingZeros();
            if (bd.scale() < 0) {
                bd = bd.setScale(0);
            }
            return bd;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
