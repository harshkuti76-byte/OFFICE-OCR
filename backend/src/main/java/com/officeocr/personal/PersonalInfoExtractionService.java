package com.officeocr.personal;

import com.officeocr.extraction.FieldNormalizationService;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/**
 * Reusable offline multi-document personal information extraction & validation service.
 * Extracts personal details from CIBIL/CRIF reports (PDF, HTML, HTM, scanned images),
 * PAN, Aadhaar, Application, Profile, and TXT documents for PROPRIETOR, G1-G3, and other roles.
 * Never reconstructs masked digits, never logs raw sensitive IDs, and filters out bank/bureau contacts.
 */
@Service
public class PersonalInfoExtractionService {

    private static final DateTimeFormatter DD_MM_YYYY = DateTimeFormatter.ofPattern("dd-MM-uuuu");
    private static final Pattern PAN_RE = Pattern.compile("(?<![A-Z0-9])([A-Z]{5}[0-9]{4}[A-Z])(?![A-Z0-9])");
    private static final Pattern AADHAAR_RE = Pattern.compile("(?<![\\dA-Z])([X*]{4}[\\s-]?[X*]{4}[\\s-]?\\d{4}|\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4})(?![\\dA-Z])");
    private static final Pattern EMAIL_RE = Pattern.compile("(?i)\\b([a-z0-9._%+\\-]+@[a-z0-9.\\-]+\\.[a-z]{2,})\\b");
    private static final Pattern PHONE_CAND_RE = Pattern.compile("(?:\\+?91[\\s\\-]?|0)?([6-9]\\d{4}[\\s\\-]?\\d{5}|[6-9]\\d{9})(?!\\d)");
    private static final Pattern LANDLINE_RE = Pattern.compile("\\b(0\\d{2,4}[\\s\\-]\\d{6,8})\\b");
    private static final Pattern PIN_RE = Pattern.compile("\\b([1-9]\\d{5})\\b");
    private static final Pattern REPORTED_DATE_RE = Pattern.compile(
            "(?i)(?:date\\s+reported|reported\\s+(?:on|date)|as\\s+on)\\s*[:\\-]?\\s*(\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{4}|\\d{4}-\\d{2}-\\d{2})"
    );
    private static final Pattern LABELED_LINE_RE = Pattern.compile("(?im)^\\s*([A-Za-z][A-Za-z0-9\\s'/().\\-&]{1,42})\\s*[:\\-]\\s*(.+?)\\s*$");

    private static final Set<String> EXCLUDED_EMAIL_DOMAINS = Set.of(
            "cibil.com", "transunion.com", "transunioncibil.com",
            "crifhighmark.com", "crif.com", "experian.com", "equifax.com",
            "hdfcbank.com", "icicibank.com", "sbi.co.in", "axisbank.com",
            "kotak.com", "bankofbaroda.co.in", "bankofbaroda.com", "pnb.co.in",
            "canarabank.com", "unionbankofindia.co.in", "idbibank.co.in", "yesbank.in"
    );

    private static final Set<String> EXCLUDED_EMAIL_PREFIXES = Set.of(
            "noreply", "no-reply", "donotreply", "do-not-reply", "support",
            "care", "customercare", "grievance", "helpdesk", "feedback", "alerts", "info"
    );

    private static final List<String> BUREAU_ADDRESS_MARKERS = List.of(
            "transunion cibil", "cibil limited", "one india bulls", "crif high mark",
            "high mark credit", "head office", "corporate office", "registered office of the bank",
            "ifsc", "micr", "lender address", "branch address"
    );

    private static final List<String> INDIAN_STATES = List.of(
            "GUJARAT", "MAHARASHTRA", "RAJASTHAN", "MADHYA PRADESH", "UTTAR PRADESH",
            "KARNATAKA", "TAMIL NADU", "TELANGANA", "ANDHRA PRADESH", "KERALA",
            "WEST BENGAL", "DELHI", "HARYANA", "PUNJAB", "BIHAR", "ODISHA", "ASSAM",
            "JHARKHAND", "CHHATTISGARH", "UTTARAKHAND", "GOA", "HIMACHAL PRADESH"
    );

    private final FieldNormalizationService normalizationService;

    public PersonalInfoExtractionService(FieldNormalizationService normalizationService) {
        this.normalizationService = normalizationService;
    }

    public record AddressCandidate(
            String addressType,
            String fullAddress,
            String city,
            String state,
            String pinCode,
            String dateReported,
            boolean primary,
            String sourceDocument,
            int pageNumber
    ) {}

    public record ContactCandidate(
            String value,
            String type,
            boolean primary,
            String sourceDocument,
            int pageNumber,
            String evidence
    ) {}

    public record PersonalInfoItem(
            String semanticField,
            String value,
            String label,
            boolean primary,
            String sourceDocument,
            int pageNumber,
            String evidence
    ) {}

    public record ExtractedPersonalInfo(
            List<PersonalInfoItem> items,
            List<ContactCandidate> mobiles,
            List<ContactCandidate> landlines,
            List<ContactCandidate> emails,
            List<AddressCandidate> addresses
    ) {}

    public ExtractedPersonalInfo extractFromText(
            String text, String documentId, String filename, String docType, int pageNumber, String ocrEngine
    ) {
        List<PersonalInfoItem> items = new ArrayList<>();
        List<ContactCandidate> mobiles = new ArrayList<>();
        List<ContactCandidate> landlines = new ArrayList<>();
        List<ContactCandidate> emails = new ArrayList<>();
        List<AddressCandidate> addresses = new ArrayList<>();

        if (text == null || text.isBlank()) {
            return new ExtractedPersonalInfo(items, mobiles, landlines, emails, addresses);
        }

        Set<String> seenMob = new LinkedHashSet<>();
        Set<String> seenLand = new LinkedHashSet<>();
        Set<String> seenEmail = new LinkedHashSet<>();
        Set<String> seenAddr = new LinkedHashSet<>();

        String[] lines = text.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String rawLine = lines[i].trim();
            if (rawLine.isEmpty()) continue;
            boolean isPrimaryLine = rawLine.toLowerCase(Locale.ROOT).contains("primary")
                    || rawLine.toLowerCase(Locale.ROOT).contains("verified");

            Matcher lm = LABELED_LINE_RE.matcher(rawLine);
            if (lm.matches()) {
                String label = lm.group(1).trim();
                String lowLabel = label.toLowerCase(Locale.ROOT);
                String val = lm.group(2).trim();
                if (val.isEmpty()) continue;

                if (lowLabel.equals("consumer name") || lowLabel.equals("applicant name")
                        || lowLabel.equals("borrower name") || lowLabel.equals("full name")
                        || lowLabel.equals("cardholder name") || lowLabel.equals("name")) {
                    if (isPlausiblePersonName(val)) {
                        items.add(new PersonalInfoItem("PROP_NAME", val, label, isPrimaryLine, filename, pageNumber, rawLine));
                    }
                } else if (lowLabel.equals("father's name") || lowLabel.equals("father name")
                        || lowLabel.equals("fathers name") || lowLabel.equals("name of father")
                        || lowLabel.equals("s/o") || lowLabel.equals("d/o")
                        || lowLabel.equals("son of") || lowLabel.equals("daughter of")) {
                    // Explicit Father's Name ONLY — never C/O or husband name!
                    if (isPlausiblePersonName(val)) {
                        items.add(new PersonalInfoItem("PROP_FATHER_NAME", val, label, isPrimaryLine, filename, pageNumber, rawLine));
                    }
                } else if (lowLabel.equals("date of birth") || lowLabel.equals("dob") || lowLabel.equals("birth date")) {
                    String normDob = normalizeFullDob(val);
                    if (normDob != null) {
                        items.add(new PersonalInfoItem("PROP_DOB", normDob, label, isPrimaryLine, filename, pageNumber, rawLine));
                    }
                } else if (lowLabel.equals("gender") || lowLabel.equals("sex")) {
                    String g = normalizeGender(val);
                    if (g != null) {
                        items.add(new PersonalInfoItem("PROP_GENDER", g, label, isPrimaryLine, filename, pageNumber, rawLine));
                    }
                } else if (lowLabel.contains("pan") || lowLabel.equals("income tax id") || lowLabel.equals("tax id")) {
                    Matcher pm = PAN_RE.matcher(val.toUpperCase(Locale.ROOT).replaceAll("\\s+", ""));
                    if (pm.find()) {
                        String pan = pm.group(1);
                        items.add(new PersonalInfoItem("PROP_PAN", pan, label, isPrimaryLine, filename, pageNumber,
                                label + ": " + maskPan(pan)));
                    }
                } else if (lowLabel.contains("aadhaar") || lowLabel.contains("aadhar") || lowLabel.contains("adhar")
                        || lowLabel.equals("uid") || lowLabel.equals("uid number")) {
                    Matcher am = AADHAAR_RE.matcher(val.toUpperCase(Locale.ROOT));
                    if (am.find()) {
                        String aadhaar = am.group(1).replaceAll("\\s+", " ").trim();
                        items.add(new PersonalInfoItem("PROP_AADHAAR", aadhaar, label, isPrimaryLine, filename, pageNumber,
                                label + ": " + maskAadhaar(aadhaar)));
                    }
                } else if (lowLabel.contains("qualification") || lowLabel.equals("education")) {
                    if (isPlausibleBackgroundOrQualification(val)) {
                        items.add(new PersonalInfoItem("PROP_QUALIFICATION", val, label, isPrimaryLine, filename, pageNumber, rawLine));
                    }
                } else if (lowLabel.contains("occupation") || lowLabel.contains("employment")
                        || lowLabel.contains("background") || lowLabel.contains("experience")
                        || lowLabel.equals("profile")) {
                    if (isPlausibleBackgroundOrQualification(val)) {
                        items.add(new PersonalInfoItem("PROP_BACKGROUND", val, label, isPrimaryLine, filename, pageNumber, rawLine));
                    }
                } else if (lowLabel.contains("address") && !lowLabel.contains("email")) {
                    if (!isBureauOrBankAddress(val) && !val.equalsIgnoreCase("Address Category") && val.length() >= 10) {
                        String dateRep = extractReportedDate(rawLine, (i + 1 < lines.length ? lines[i + 1] : ""));
                        String addrType = classifyAddressType(lowLabel);
                        AddressCandidate ac = buildAddress(addrType, val, dateRep, isPrimaryLine, filename, pageNumber);
                        String key = ac.fullAddress().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
                        if (seenAddr.add(key)) {
                            addresses.add(ac);
                            items.add(new PersonalInfoItem("PROP_ADDRESS", ac.fullAddress(), label + " [" + addrType + "]",
                                    isPrimaryLine, filename, pageNumber, rawLine));
                        }
                    }
                } else if (lowLabel.contains("email") || lowLabel.contains("e-mail")) {
                    extractEmailsFromLine(val, isPrimaryLine, filename, pageNumber, rawLine, seenEmail, emails, items);
                } else if (lowLabel.contains("mobile") || lowLabel.contains("cell")
                        || lowLabel.contains("phone") || lowLabel.contains("telephone")
                        || lowLabel.contains("contact") || lowLabel.equals("tel")) {
                    extractPhonesFromLine(val, lowLabel, isPrimaryLine, filename, pageNumber, rawLine, seenMob, seenLand, mobiles, landlines, items);
                }
            }
        }

        return new ExtractedPersonalInfo(items, mobiles, landlines, emails, addresses);
    }

    public String normalizeIndianMobile(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 14 && digits.startsWith("0091")) {
            digits = digits.substring(4);
        } else if (digits.length() == 12 && digits.startsWith("91")) {
            digits = digits.substring(2);
        } else if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        if (digits.length() == 10 && digits.charAt(0) >= '6' && digits.charAt(0) <= '9') {
            return digits;
        }
        return null;
    }

    public boolean isValidPersonalEmail(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String e = raw.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL_RE.matcher(e).matches()) return false;
        int at = e.indexOf('@');
        if (at <= 0 || at == e.length() - 1) return false;
        String local = e.substring(0, at);
        String domain = e.substring(at + 1);
        if (EXCLUDED_EMAIL_DOMAINS.contains(domain)) return false;
        for (String banned : EXCLUDED_EMAIL_DOMAINS) {
            if (domain.endsWith("." + banned)) return false;
        }
        for (String pfx : EXCLUDED_EMAIL_PREFIXES) {
            if (local.equals(pfx) || local.startsWith(pfx + ".") || local.startsWith(pfx + "-")) {
                return false;
            }
        }
        return true;
    }

    public boolean isBureauOrBankAddress(String address) {
        if (address == null || address.isBlank()) return true;
        String low = address.toLowerCase(Locale.ROOT);
        for (String m : BUREAU_ADDRESS_MARKERS) {
            if (low.contains(m)) return true;
        }
        return false;
    }

    public String classifyAddressType(String labelLower) {
        if (labelLower.contains("permanent")) return "PERMANENT";
        if (labelLower.contains("residential") || labelLower.contains("residence") || labelLower.contains("home")) return "RESIDENTIAL";
        if (labelLower.contains("current") || labelLower.contains("present") || labelLower.contains("correspondence")) return "CURRENT";
        if (labelLower.contains("office") || labelLower.contains("business") || labelLower.contains("work")) return "OFFICE";
        if (labelLower.contains("old") || labelLower.contains("previous") || labelLower.contains("former")) return "OLD";
        return "UNKNOWN";
    }

    public String normalizeFullDob(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        // Never manufacture complete DOB from year of birth alone!
        if (trimmed.matches("^\\d{4}$")) return null;
        LocalDate d = normalizationService.parseUnambiguousDate(trimmed);
        return d != null ? d.format(DD_MM_YYYY) : null;
    }

    private String normalizeGender(String raw) {
        String u = raw.trim().toUpperCase(Locale.ROOT);
        if (u.startsWith("M") && (u.equals("M") || u.startsWith("MALE"))) return "MALE";
        if (u.startsWith("F") && (u.equals("F") || u.startsWith("FEMALE"))) return "FEMALE";
        if (u.startsWith("OTHER") || u.startsWith("TRANSGENDER")) return "OTHER";
        return null;
    }

    public static boolean isPlausiblePersonName(String val) {
        if (val == null) return false;
        String v = val.trim();
        if (v.length() < 2 || v.length() > 80) return false;
        // Reject digits, colons, slashes, @, parentheses, brackets, and symbol noise (e.g. "Universal ID Number (UID)", "D.O.B:22/10/1988")
        if (v.matches(".*[\\d:/@()\\[\\]#%*].*")) return false;
        String u = v.toUpperCase(Locale.ROOT);
        String[] bannedPhrases = {
                "D.O.B", "DATE OF BIRTH", "TRANSUNION", "CRIF HIGH MARK", "OCCUPATION CODE",
                "ACCOUNT STATUS", "PERSONAL INFORMATION", "CONSUMER NAME", "APPLICANT NAME",
                "BORROWER NAME", "REPORT DATE", "NOT AVAILABLE", "NOT REPORTED",
                "CONTROL NUMBER", "REFERENCE NO", "REPORT REFERENCE", "INCOME TAX",
                "PERMANENT ACCOUNT", "IDENTIFICATION INFORMATION", "ADDRESS CATEGORY",
                "CODE DESCRIPTION", "RATION CARD", "UNIVERSAL ID", "DRIVER'S LICENSE",
                "DRIVERS LICENSE", "DRIVING LICENCE", "VOTER ID", "PASSPORT NUMBER",
                "ACCOUNT NUMBER", "AADHAAR NUMBER", "AADHAR NUMBER", "CREDIT SCORE"
        };
        for (String b : bannedPhrases) {
            if (u.contains(b)) return false;
        }
        // Reject any standalone document/ID/table/legend header token
        Set<String> bannedTokens = Set.of(
                "PAN", "DOB", "UID", "ID", "GENDER", "ADDRESS", "NA", "NONE", "NIL",
                "MALE", "FEMALE", "OTHER", "NAME", "NUMBER", "NO", "CARD", "PASSPORT",
                "LICENSE", "LICENCE", "DRIVER", "DRIVERS", "RATION", "UNIVERSAL", "VOTER",
                "IDENTIFICATION", "IDENTIFICATIONS", "DOCUMENT", "DOCUMENTS", "ACCOUNT",
                "ACCOUNTS", "STATUS", "REPORT", "SECTION", "LEGEND", "GLOSSARY",
                "OCCUPATION", "CATEGORY", "SUMMARY", "DESCRIPTION", "CODE", "CODES",
                "TYPE", "TYPES", "ENQUIRY", "ENQUIRIES", "CONTROL", "REFERENCE",
                "AADHAAR", "AADHAR", "AADHER", "BIRTH", "DATE", "MOBILE", "EMAIL",
                "TELEPHONE", "PHONE", "CREDIT", "SCORE", "CIBIL", "CRIF", "BUREAU",
                "BANK", "PERMANENT", "AUTHORITY", "INDIA", "SIGNATURE", "INFORMATION"
        );
        String[] tokens = u.replaceAll("[^\\p{L}'\\s.-]", " ").trim().split("\\s+");
        if (tokens.length == 0 || tokens.length > 6) return false;
        for (String tok : tokens) {
            String cleanTok = tok.replaceAll("^[.'-]+|[.'-]+$", "");
            if (cleanTok.isEmpty()) continue;
            if (bannedTokens.contains(cleanTok)) return false;
        }
        // Must contain at least two Unicode letters (supports English, Gujarati, Hindi person names)
        long letters = v.codePoints().filter(Character::isLetter).count();
        return letters >= 2;
    }

    public static boolean isPlausibleBackgroundOrQualification(String val) {
        if (val == null) return false;
        String v = val.trim();
        if (v.length() < 3) return false;
        String low = v.toLowerCase(Locale.ROOT).replaceAll("[\\s:_-]+", " ").trim();
        Set<String> headings = Set.of(
                "occupation codes", "occupation code", "codes", "code", "details",
                "employment details", "occupation", "background", "profile",
                "summary", "information", "na", "n/a", "none", "nil", "not reported",
                "not available", "educational qualification", "qualification", "education"
        );
        return !headings.contains(low);
    }

    private void extractEmailsFromLine(
            String val, boolean isPrimary, String filename, int pageNumber, String evidence,
            Set<String> seen, List<ContactCandidate> emails, List<PersonalInfoItem> items
    ) {
        Matcher em = EMAIL_RE.matcher(val.replaceAll("\\s*@\\s*", "@").replaceAll("\\s*\\.\\s*", "."));
        while (em.find()) {
            String candidate = em.group(1).trim().toLowerCase(Locale.ROOT);
            if (isValidPersonalEmail(candidate) && seen.add(candidate)) {
                emails.add(new ContactCandidate(candidate, "EMAIL", isPrimary, filename, pageNumber, evidence));
                items.add(new PersonalInfoItem("PROP_EMAIL", candidate, isPrimary ? "Primary Email" : "Email",
                        isPrimary, filename, pageNumber, evidence));
            }
        }
    }

    private void extractPhonesFromLine(
            String val, String lowLabel, boolean isPrimary, String filename, int pageNumber, String evidence,
            Set<String> seenMob, Set<String> seenLand,
            List<ContactCandidate> mobiles, List<ContactCandidate> landlines, List<PersonalInfoItem> items
    ) {
        // Keep landlines separate!
        Matcher lm = LANDLINE_RE.matcher(val);
        while (lm.find()) {
            String ll = lm.group(1).trim();
            if (seenLand.add(ll)) {
                landlines.add(new ContactCandidate(ll, "LANDLINE", isPrimary, filename, pageNumber, evidence));
            }
        }
        // Reject long account numbers (>= 13 consecutive digits)
        String[] tokens = val.split("[,;/|]+");
        for (String tok : tokens) {
            String cleanedDigits = tok.replaceAll("\\D", "");
            if (cleanedDigits.length() > 12 && !(cleanedDigits.length() == 14 && cleanedDigits.startsWith("0091"))) continue;
            if (tok.trim().startsWith("0") && tok.contains("-") && cleanedDigits.length() >= 9 && cleanedDigits.length() <= 11) {
                continue;
            }
            Matcher pm = PHONE_CAND_RE.matcher(cleanedDigits.startsWith("0091") ? cleanedDigits.substring(2) : cleanedDigits);
            while (pm.find()) {
                String norm = normalizeIndianMobile(pm.group(0));
                if (norm != null && seenMob.add(norm)) {
                    boolean prim = isPrimary || lowLabel.contains("primary");
                    mobiles.add(new ContactCandidate(norm, "MOBILE", prim, filename, pageNumber, evidence));
                    items.add(new PersonalInfoItem("PROP_MOBILE", norm, prim ? "Primary Mobile" : "Mobile",
                            prim, filename, pageNumber, evidence));
                }
            }
        }
    }

    private AddressCandidate buildAddress(
            String type, String rawAddr, String dateReported, boolean isPrimary, String filename, int pageNumber
    ) {
        String clean = rawAddr.replaceAll("\\s+", " ").trim();
        String pin = null;
        Matcher pm = PIN_RE.matcher(clean);
        while (pm.find()) {
            pin = pm.group(1);
        }
        String state = null;
        String upper = clean.toUpperCase(Locale.ROOT);
        for (String st : INDIAN_STATES) {
            if (upper.contains(st)) {
                state = st;
                break;
            }
        }
        String city = null;
        String[] parts = clean.split(",");
        if (parts.length >= 2) {
            String candidate = parts[Math.max(0, parts.length - 2)].replaceAll("[-\\d]", "").trim();
            if (candidate.length() >= 2 && (state == null || !candidate.equalsIgnoreCase(state))) {
                city = candidate;
            }
        }
        return new AddressCandidate(type, clean, city, state, pin, dateReported, isPrimary, filename, pageNumber);
    }

    private String extractReportedDate(String line, String nextLine) {
        Matcher m = REPORTED_DATE_RE.matcher(line + " " + (nextLine == null ? "" : nextLine));
        if (m.find()) {
            return normalizeFullDob(m.group(1));
        }
        return null;
    }

    public static String maskPan(String pan) {
        if (pan == null || pan.length() < 10) return pan;
        return pan.substring(0, 2) + "******" + pan.substring(pan.length() - 2);
    }

    public static String maskAadhaar(String raw) {
        if (raw == null) return null;
        String digits = raw.replaceAll("\\D", "");
        if (digits.length() == 12) return "XXXX XXXX " + digits.substring(8);
        return raw;
    }
}

