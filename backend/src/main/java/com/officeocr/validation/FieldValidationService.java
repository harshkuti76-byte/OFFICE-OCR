package com.officeocr.validation;

import com.officeocr.extraction.AddressNormalizationService;
import com.officeocr.extraction.FieldNormalizationService;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class FieldValidationService {

    private static final Pattern PAN_RE = Pattern.compile("^[A-Z]{5}[0-9]{4}[A-Z]$");
    private static final Pattern GSTIN_RE = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");
    private static final Pattern UDYAM_RE = Pattern.compile("^UDYAM-[A-Z]{2}-[0-9]{2}-[0-9]{7}$");
    private static final Pattern MOBILE_RE = Pattern.compile("^[6-9][0-9]{9}$");
    private static final Pattern EMAIL_RE = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern CMR_RE = Pattern.compile("^CMR-(?:10|[1-9])$");
    private static final Pattern SCORE_RE = Pattern.compile("^(?:[3-8][0-9]{2}|900)$");
    private static final Pattern PIN_RE = Pattern.compile("\\b([1-9][0-9]{5})\\b");
    private static final Pattern GENERIC_ACTIVITY_RE = Pattern.compile("^(?:services|manufacturing|trading|wholesale|retail)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPECIAL_BUREAU_RE = Pattern.compile("^(?:NH|NA|N/A|NO[-\\s]?HIT|NOT APPLICABLE|-1|000-1|[A-Z]{2,4}[-/]\\d+)$");
    private static final DateTimeFormatter OUTPUT_DATE_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final String GST_CHARSET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final LocalDate MIN_VALID_DOB = LocalDate.of(1900, 1, 1);

    // Verhoeff tables for 12-digit Aadhaar checksum verification
    private static final int[][] VERHOEFF_D = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, {1, 2, 3, 4, 0, 6, 7, 8, 9, 5},
            {2, 3, 4, 0, 1, 7, 8, 9, 5, 6}, {3, 4, 0, 1, 2, 8, 9, 5, 6, 7},
            {4, 0, 1, 2, 3, 9, 5, 6, 7, 8}, {5, 9, 8, 7, 6, 0, 4, 3, 2, 1},
            {6, 5, 9, 8, 7, 1, 0, 4, 3, 2}, {7, 6, 5, 9, 8, 2, 1, 0, 4, 3},
            {8, 7, 6, 5, 9, 3, 2, 1, 0, 4}, {9, 8, 7, 6, 5, 4, 3, 2, 1, 0}
    };
    private static final int[][] VERHOEFF_P = {
            {0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, {1, 5, 7, 6, 2, 8, 3, 0, 9, 4},
            {5, 8, 0, 3, 7, 9, 6, 1, 4, 2}, {8, 9, 1, 6, 0, 4, 3, 5, 2, 7},
            {9, 4, 5, 3, 1, 2, 6, 8, 7, 0}, {4, 2, 8, 6, 5, 7, 3, 9, 0, 1},
            {2, 7, 9, 3, 8, 0, 6, 4, 1, 5}, {7, 0, 4, 6, 9, 1, 3, 2, 5, 8}
    };

    private final FieldNormalizationService normalizationService;
    private final AddressNormalizationService addressNormalizationService;

    public FieldValidationService(
            FieldNormalizationService normalizationService,
            AddressNormalizationService addressNormalizationService
    ) {
        this.normalizationService = normalizationService;
        this.addressNormalizationService = addressNormalizationService;
    }

    public static final ZoneId INDIA_ZONE = ZoneId.of("Asia/Kolkata");
    public record ValidationOutcome(String status, String normalizedValue, List<String> warnings) {}
    public record DetailedAge(int years, int months, int days) {}

    public ValidationOutcome validate(String fieldCode, String rawValue) {
        String val = rawValue == null ? "" : rawValue.trim();
        if (val.isEmpty()) {
            return new ValidationOutcome("MISSING", "", List.of());
        }
        String code = fieldCode.toUpperCase(Locale.ROOT);
        List<String> warnings = new ArrayList<>();

        if (code.matches("(?:PROPNAME|PROPFANAME|G[0-9]+NAME|G[0-9]+FANAME)'")) {
            if (!com.officeocr.personal.PersonalInfoExtractionService.isPlausiblePersonName(val)) {
                warnings.add("Person name must contain a valid Unicode name and cannot be an identifier, date, label, email, or phone number");
                return new ValidationOutcome("INVALID", val, warnings);
            }
            return new ValidationOutcome("VALID", normalizationService.normalizeWhitespace(val), warnings);
        }

        if (code.contains("PAN")) {
            String norm = normalizationService.normalizeIdentifier(val);
            if (!PAN_RE.matcher(norm).matches()) {
                warnings.add("Invalid PAN format");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if ("FGST'".equals(code)) {
            String norm = normalizationService.normalizeIdentifier(val);
            if (!isValidGstin(norm)) {
                warnings.add("Invalid GSTIN format or checksum");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if ("FUDYAM'".equals(code)) {
            String norm = normalizationService.normalizeIdentifier(val);
            if (!UDYAM_RE.matcher(norm).matches()) {
                warnings.add("Invalid Udyam number format");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if (code.contains("ADHAR")) {
            String norm = val.replaceAll("[\\s-]+", "").toUpperCase(Locale.ROOT);
            if (norm.contains("X") || norm.contains("*")) {
                warnings.add("Masked Aadhaar preserved; cannot reconstruct hidden digits");
                return new ValidationOutcome("INVALID", val.trim(), warnings);
            }
            if (!norm.matches("^[2-9][0-9]{11}$")) {
                warnings.add("Invalid 12-digit Aadhaar format");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            if (!isValidVerhoeffAadhaar(norm)) {
                warnings.add("Aadhaar failed Verhoeff checksum verification");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if (code.contains("MOB")) {
            String digits = normalizationService.normalizeMobile(val);
            if (!MOBILE_RE.matcher(digits).matches()) {
                warnings.add("Invalid 10-digit Indian mobile number");
                return new ValidationOutcome("INVALID", digits, warnings);
            }
            return new ValidationOutcome("VALID", digits, warnings);
        }

        if (code.contains("EMAIL")) {
            String norm = normalizationService.normalizeEmail(val);
            if (!EMAIL_RE.matcher(norm).matches()) {
                warnings.add("Invalid email format");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if (code.endsWith("DATE'") || "PROPDOB'".equals(code)) {
            LocalDate parsed = normalizationService.parseUnambiguousDate(val);
            if (parsed == null) {
                warnings.add("Unrecognized or incomplete date format: " + val);
                return new ValidationOutcome("INVALID", val, warnings);
            }
            LocalDate todayIndia = LocalDate.now(INDIA_ZONE);
            if ("PROPDOB'".equals(code)) {
                if (parsed.isAfter(todayIndia)) {
                    warnings.add("DOB cannot be in the future: " + val);
                    return new ValidationOutcome("INVALID", val, warnings);
                }
                if (parsed.isBefore(MIN_VALID_DOB) || Period.between(parsed, todayIndia).getYears() < 14) {
                    warnings.add("Proprietor DOB outside realistic working age range: " + val);
                    return new ValidationOutcome("INVALID", val, warnings);
                }
            } else if (("FUDYAMDATE'".equals(code) || "FGSTDATE'".equals(code)) && parsed.isAfter(todayIndia)) {
                warnings.add("Registration/Incorporation date cannot be in the future: " + val);
                return new ValidationOutcome("INVALID", val, warnings);
            }
            DateTimeFormatter bureauDateFormat = ("PCRIFDATE'".equals(code) || "PCIBILDATE'".equals(code))
                    ? DateTimeFormatter.ofPattern("dd/MM/yyyy") : OUTPUT_DATE_FMT;
            return new ValidationOutcome("VALID", parsed.format(bureauDateFormat), warnings);
        }

        if ("FCCIBIL'".equals(code)) {
            String norm = normalizationService.normalizeCreditScoreOrRank(val);
            if (!CMR_RE.matcher(norm).matches()) {
                warnings.add("Expected commercial CMR rank (CMR-1 to CMR-10)");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if ("FCRIF'".equals(code)) {
            String norm = normalizationService.normalizeCreditScoreOrRank(val).toUpperCase(Locale.ROOT);
            if (!SCORE_RE.matcher(norm).matches() && !SPECIAL_BUREAU_RE.matcher(norm).matches()) {
                warnings.add("Commercial CRIF score/code outside expected format");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if ("PCIBIL'".equals(code)) {
            String norm = normalizationService.normalizeCreditScoreOrRank(val).toUpperCase(Locale.ROOT);
            if (SCORE_RE.matcher(norm).matches()) {
                return new ValidationOutcome("VALID", norm, warnings);
            }
            if (SPECIAL_BUREAU_RE.matcher(norm).matches() || java.util.Set.of("NO HISTORY","NOT AVAILABLE","DOES NOT EXIST").contains(norm)) {
                warnings.add("Special personal CIBIL score status preserved for review: " + norm);
                return new ValidationOutcome("REVIEW_REQUIRED", norm, warnings);
            }
            warnings.add("Personal CIBIL score outside expected 300-900 range");
            return new ValidationOutcome("INVALID", norm, warnings);
        }

        if ("PCRIF'".equals(code)) {
            String norm = normalizationService.normalizeCreditScoreOrRank(val);
            if (!SCORE_RE.matcher(norm).matches()) {
                warnings.add("Credit score outside expected 300-900 range");
                return new ValidationOutcome("INVALID", norm, warnings);
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        if ("FRADD'".equals(code) || "FFADD'".equals(code) || "PROPADD'".equals(code)) {
            if (normalizationService.parseUnambiguousDate(val) != null) {
                return new ValidationOutcome("INVALID", null, List.of("A date cannot be used as an address"));
            }
            String formatted = addressNormalizationService.formatStructuredAddress(val);
            if (!PIN_RE.matcher(formatted).find()) {
                warnings.add("Address missing valid 6-digit Indian PIN code; verify manually");
            }
            return new ValidationOutcome("VALID", formatted, warnings);
        }

        if ("FACTIVITY'".equals(code)) {
            String norm = normalizationService.normalizeWhitespace(val);
            if (GENERIC_ACTIVITY_RE.matcher(norm).matches()) {
                warnings.add("Generic activity label detected; Udyam NIC-5 activity description required");
            }
            return new ValidationOutcome("VALID", norm, warnings);
        }

        return new ValidationOutcome("VALID", normalizationService.normalizeWhitespace(val), warnings);
    }

    public String extractEmbeddedPan(String gstin) {
        if (gstin == null) return null;
        String norm = normalizationService.normalizeIdentifier(gstin);
        if (!isValidGstin(norm)) return null;
        return norm.substring(2, 12);
    }

    public LocalDate parseDate(String val) {
        return normalizationService.parseUnambiguousDate(val);
    }

    public DetailedAge calculateDetailedAge(String dobValue, LocalDate referenceDate) {
        LocalDate dob = parseDate(dobValue);
        LocalDate ref = referenceDate != null ? referenceDate : LocalDate.now(INDIA_ZONE);
        if (dob == null || dob.isAfter(ref)) return null;
        Period p = Period.between(dob, ref);
        return new DetailedAge(p.getYears(), p.getMonths(), p.getDays());
    }

    public Integer calculateAge(String dobValue, LocalDate referenceDate) {
        DetailedAge d = calculateDetailedAge(dobValue, referenceDate);
        return d == null ? null : d.years();
    }

    public boolean isValidVerhoeffAadhaar(String digits12) {
        if (digits12 == null || !digits12.matches("^[0-9]{12}$")) return false;
        int c = 0;
        for (int i = 0; i < digits12.length(); i++) {
            int digit = digits12.charAt(digits12.length() - 1 - i) - '0';
            c = VERHOEFF_D[c][VERHOEFF_P[i % 8][digit]];
        }
        return c == 0;
    }

    private boolean isValidGstin(String gstin) {
        if (!GSTIN_RE.matcher(gstin).matches()) return false;
        int stateCode = Integer.parseInt(gstin.substring(0, 2));
        if (!((stateCode >= 1 && stateCode <= 38) || stateCode == 97 || stateCode == 99)) {
            return false;
        }
        int total = 0;
        for (int i = 0; i < 14; i++) {
            int val = GST_CHARSET.indexOf(gstin.charAt(i));
            int factor = (i % 2 == 0) ? 1 : 2;
            int prod = val * factor;
            total += (prod / 36) + (prod % 36);
        }
        int check = (36 - (total % 36)) % 36;
        return gstin.charAt(14) == GST_CHARSET.charAt(check);
    }
}
