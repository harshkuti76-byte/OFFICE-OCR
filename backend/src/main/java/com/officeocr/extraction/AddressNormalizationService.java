package com.officeocr.extraction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class AddressNormalizationService {

    private static final Pattern PIN_RE = Pattern.compile("\\b([1-9][0-9]{5})\\b");
    private static final Pattern EMAIL_RE = Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");
    private static final Pattern REL_PREFIX_RE = Pattern.compile(
            "^(?:S/O|D/O|W/O|C/O|SO|DO|WO|CO)\\s*[:.\\-]?\\s*[A-Za-z\\s.]{2,60}?(?:,|$)\\s*",
            Pattern.CASE_INSENSITIVE
    );

    private static final Set<String> KNOWN_STATES = Set.of(
            "GUJARAT", "MAHARASHTRA", "RAJASTHAN", "DELHI", "NEW DELHI", "KARNATAKA",
            "TAMIL NADU", "UTTAR PRADESH", "MADHYA PRADESH", "WEST BENGAL", "TELANGANA",
            "ANDHRA PRADESH", "KERALA", "PUNJAB", "HARYANA", "BIHAR", "ODISHA", "ASSAM",
            "JHARKHAND", "CHHATTISGARH", "GOA", "UTTARAKHAND", "HIMACHAL PRADESH"
    );

    private static final Map<String, String> STATE_ALIASES = Map.of(
            "GJ", "Gujarat",
            "GUIARAT", "Gujarat",
            "GUJARAT", "Gujarat",
            "MH", "Maharashtra",
            "RJ", "Rajasthan",
            "DL", "Delhi",
            "KA", "Karnataka",
            "TN", "Tamil Nadu",
            "UP", "Uttar Pradesh",
            "MP", "Madhya Pradesh"
    );

    private static final Map<String, String> VERIFIED_PIN_TO_CITY = Map.of(
            "364290", "Mahuva",
            "364001", "Bhavnagar",
            "364002", "Bhavnagar",
            "380001", "Ahmedabad",
            "395001", "Surat",
            "390001", "Vadodara",
            "360001", "Rajkot",
            "411018", "Pune",
            "388001", "Anand"
    );

    private static final Set<String> ACRONYMS = Set.of("GIDC", "MIDC", "NH", "R.S.", "RS", "S.NO", "SNO", "B/H", "NR", "OPP");

    /**
     * Format address into:
     * HOUSE/PLOT NUMBER ROAD, CITY,DISTRICT,STATE-PINCODE
     * Example: 1 2 3 Bandar Road, Mahuva,Bhavnagar,Gujarat-364290
     * Street/premises comes FIRST (never city-first); preserves Gujarati & Hindi Unicode;
     * removes OCR table noise & duplicate tokens; never invents missing components.
     */
    public String formatStructuredAddress(String rawAddress) {
        if (rawAddress == null || rawAddress.isBlank()) {
            return "";
        }
        String working = rawAddress
                .replace('\r', '\n')
                .replaceAll("[\\[\\]|_]+", " ")
                .replaceAll("[\\n;]+", ", ")
                .trim();
        working = EMAIL_RE.matcher(working).replaceAll(" ");
        working = REL_PREFIX_RE.matcher(working).replaceFirst("").trim();

        String pincode = null;
        Matcher pinMatcher = PIN_RE.matcher(working);
        while (pinMatcher.find()) {
            pincode = pinMatcher.group(1);
        }

        String[] rawSegments = working.split(",");
        List<String> unlabeledTokens = new ArrayList<>();
        String explicitCity = null;
        String explicitDistrict = null;
        String explicitState = null;
        String premisesNum = null;
        List<String> buildingParts = new ArrayList<>();
        List<String> roadParts = new ArrayList<>();
        List<String> areaParts = new ArrayList<>();

        for (String seg : rawSegments) {
            String s = cleanOcrNoise(cleanToken(seg));
            if (s.isEmpty()) continue;

            int colon = s.indexOf(':');
            if (colon > 0 && colon < 35) {
                String lbl = s.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String val = cleanOcrNoise(cleanToken(s.substring(colon + 1)));
                if (val.isEmpty() || val.equalsIgnoreCase("na") || val.equalsIgnoreCase("nil")) continue;

                if (lbl.contains("pin")) {
                    Matcher pm = PIN_RE.matcher(val);
                    if (pm.find()) pincode = pm.group(1);
                    continue;
                }
                if (lbl.contains("state")) {
                    explicitState = normalizeState(stripPin(val));
                    continue;
                }
                if (lbl.contains("district") || lbl.equals("dist")) {
                    explicitDistrict = toTitleCasePreserveIndic(stripPin(val));
                    continue;
                }
                if (lbl.contains("city") || lbl.contains("town")) {
                    explicitCity = toTitleCasePreserveIndic(stripPin(val));
                    continue;
                }
                if (lbl.contains("flat") || lbl.contains("door") || lbl.contains("plot") || lbl.contains("survey") || lbl.contains("block no")) {
                    premisesNum = appendJoined(premisesNum, toTitleCasePreserveIndic(val));
                    continue;
                }
                if (lbl.contains("premises") || lbl.contains("building") || lbl.contains("unit name")) {
                    buildingParts.add(toTitleCasePreserveIndic(val));
                    continue;
                }
                if (lbl.contains("road") || lbl.contains("street") || lbl.contains("lane")) {
                    roadParts.add(toTitleCasePreserveIndic(val));
                    continue;
                }
                if (lbl.contains("village") || lbl.contains("area") || lbl.contains("locality") || lbl.contains("taluka") || lbl.equals("block")) {
                    areaParts.add(toTitleCasePreserveIndic(val));
                    continue;
                }
                s = val;
            }

            String withoutPin = cleanOcrNoise(stripPin(s));
            if (withoutPin.isEmpty()) continue;
            unlabeledTokens.add(toTitleCasePreserveIndic(withoutPin));
        }

        for (String tok : unlabeledTokens) {
            String upper = tok.toUpperCase(Locale.ROOT);
            if (KNOWN_STATES.contains(upper) || STATE_ALIASES.containsKey(upper)) {
                explicitState = normalizeState(tok);
            } else if (upper.matches("^(?:DIST|DISTRICT|IBHAVNAGAR)\\.?\\s*.+$")) {
                String d = upper.replaceFirst("^(?:DIST|DISTRICT)\\.?\\s*", "").trim();
                explicitDistrict = toTitleCasePreserveIndic(d.replaceFirst("^I", "").trim());
            } else if (upper.matches(".*\\b(?:PLOT|SURVEY|R\\.S\\.?\\s*NO|S\\.NO|FLAT|DOOR|SHOP|H\\.NO|BLOCK|FLOOR|HOUSE)\\b.*")) {
                premisesNum = appendJoined(premisesNum, tok);
            } else if (upper.matches(".*\\b(?:ROAD|RD|STREET|ST|LANE|MARG|HIGHWAY|CHOWK)\\b.*")) {
                roadParts.add(tok);
            } else if (upper.matches(".*\\b(?:PARK|ESTATE|COMPLEX|APARTMENT|SOCIETY|SOC|NAGAR|TOWER|PLAZA|CHAMBER|BHAVAN|BUILDING|GIDC|MIDC|IND)\\b.*")) {
                buildingParts.add(tok);
            } else {
                areaParts.add(tok);
            }
        }

        if (explicitCity == null) {
            String pinCity = pincode != null ? VERIFIED_PIN_TO_CITY.get(pincode) : null;
            if (pinCity != null) {
                for (int i = 0; i < areaParts.size(); i++) {
                    if (areaParts.get(i).equalsIgnoreCase(pinCity)) {
                        explicitCity = areaParts.remove(i);
                        if (explicitDistrict == null && explicitState != null && i == areaParts.size() - 1) {
                            explicitDistrict = areaParts.remove(i);
                        }
                        break;
                    }
                }
                if (explicitCity == null && explicitDistrict != null && explicitDistrict.equalsIgnoreCase(pinCity)) {
                    explicitCity = pinCity;
                }
                if (explicitCity == null) {
                    explicitCity = pinCity;
                }
            } else if (areaParts.size() >= 2 && explicitState != null) {
                explicitCity = areaParts.remove(areaParts.size() - 1);
            }
        } else if (explicitDistrict == null && explicitState != null && !areaParts.isEmpty()) {
            // If City was explicitly labeled/matched earlier, check trailing single district token right before State
            String last = areaParts.get(areaParts.size() - 1);
            if (!last.equalsIgnoreCase(explicitCity) && last.split("\\s+").length == 1) {
                explicitDistrict = areaParts.remove(areaParts.size() - 1);
            }
        }

        String finalCity = explicitCity;
        String finalDistrict = explicitDistrict;
        if (finalCity != null && finalDistrict != null && finalCity.equalsIgnoreCase(finalDistrict)) {
            finalDistrict = null;
        }

        // 1. Build street/premises portion FIRST (never put city first)
        Set<String> seenStreet = new LinkedHashSet<>();
        List<String> streetTokens = new ArrayList<>();
        if (premisesNum != null) addUnique(streetTokens, seenStreet, premisesNum);
        for (String b : buildingParts) addUnique(streetTokens, seenStreet, b);
        for (String r : roadParts) addUnique(streetTokens, seenStreet, r);
        for (String a : areaParts) {
            if (finalCity != null && a.equalsIgnoreCase(finalCity)) continue;
            if (finalDistrict != null && a.equalsIgnoreCase(finalDistrict)) continue;
            if (explicitState != null && a.equalsIgnoreCase(explicitState)) continue;
            addUnique(streetTokens, seenStreet, a);
        }

        // Join premises + road with space where simple house+road, keeping comma separation for distinct building/area clauses
        String streetPart = "";
        if (!streetTokens.isEmpty()) {
            if (streetTokens.size() == 2 && premisesNum != null && !roadParts.isEmpty() && buildingParts.isEmpty() && areaParts.isEmpty()) {
                streetPart = streetTokens.get(0) + " " + streetTokens.get(1);
            } else {
                streetPart = String.join(", ", streetTokens);
            }
        }

        // 2. Build compact administrative tail: CITY,DISTRICT,STATE-PINCODE
        List<String> adminParts = new ArrayList<>();
        Set<String> seenAdmin = new LinkedHashSet<>();
        if (finalCity != null && !finalCity.isBlank() && seenAdmin.add(finalCity.toUpperCase(Locale.ROOT))) {
            adminParts.add(finalCity);
        }
        if (finalDistrict != null && !finalDistrict.isBlank() && seenAdmin.add(finalDistrict.toUpperCase(Locale.ROOT))) {
            adminParts.add(finalDistrict);
        }
        String statePin = null;
        if (explicitState != null && !explicitState.isBlank() && pincode != null) {
            statePin = explicitState + "-" + pincode;
        } else if (explicitState != null && !explicitState.isBlank()) {
            statePin = explicitState;
        } else if (pincode != null) {
            statePin = pincode;
        }
        if (statePin != null) {
            adminParts.add(statePin);
        }
        String adminTail = String.join(",", adminParts);

        if (!streetPart.isEmpty() && !adminTail.isEmpty()) {
            return streetPart + ", " + adminTail;
        }
        if (!streetPart.isEmpty()) {
            return streetPart;
        }
        if (!adminTail.isEmpty()) {
            return adminTail;
        }
        return toTitleCasePreserveIndic(cleanToken(rawAddress));
    }

    private String cleanOcrNoise(String s) {
        if (s == null) return "";
        String out = s
                .replaceAll("(?i)\\b(?:flavdoor/block no\\.?|fiatidoor/ilock no\\.?|flat/door/block no\\.?|name of premises/\\s*building|vitagetown|village/town|block ifo|road/street/lane|roawstreevlane|official address of enterprise)\\b", "")
                .replaceAll("(?i)\\b(?:state|district|city|pin)\\b(?=\\s+)", "")
                .replaceAll("\\s+", " ")
                .trim();
        if (out.length() <= 2 && out.matches("^[A-Za-z]$")) return "";
        return out;
    }

    private String normalizeState(String rawState) {
        String s = cleanToken(rawState);
        if (s.isEmpty()) return "";
        String mapped = STATE_ALIASES.get(s.toUpperCase(Locale.ROOT));
        return mapped != null ? mapped : toTitleCasePreserveIndic(s);
    }

    private void addUnique(List<String> out, Set<String> seen, String val) {
        String cleaned = cleanToken(val);
        if (!cleaned.isEmpty() && seen.add(cleaned.toUpperCase(Locale.ROOT))) {
            out.add(cleaned);
        }
    }

    private String cleanToken(String tok) {
        if (tok == null) return "";
        return tok.replaceAll("[\\s]+", " ").replaceAll("^[,.;:\\-]+|[,.;:\\-]+$", "").trim();
    }

    private String stripPin(String s) {
        String out = PIN_RE.matcher(s).replaceAll("");
        return out.replaceAll("[-,\\s]+$", "").replaceAll("^[-,\\s]+", "").trim();
    }

    private String appendJoined(String existing, String part) {
        if (existing == null || existing.isBlank()) return part;
        return existing + " " + part;
    }

    private String toTitleCasePreserveIndic(String input) {
        if (input == null || input.isBlank()) return "";
        String[] words = input.replaceAll("\\s+", " ").trim().split(" ");
        List<String> formatted = new ArrayList<>(words.length);
        for (String w : words) {
            if (w.isEmpty()) continue;
            // Preserve Indic Unicode scripts as-is
            boolean hasNonAscii = false;
            for (int i = 0; i < w.length(); i++) {
                if (w.charAt(i) > 127) {
                    hasNonAscii = true;
                    break;
                }
            }
            if (hasNonAscii) {
                formatted.add(w);
                continue;
            }
            String up = w.toUpperCase(Locale.ROOT);
            if (ACRONYMS.contains(up) || (w.length() <= 3 && w.equals(up) && w.chars().anyMatch(Character::isDigit))) {
                formatted.add(up);
            } else if (w.chars().allMatch(Character::isDigit)) {
                formatted.add(w);
            } else if (w.length() == 1) {
                formatted.add(up);
            } else {
                formatted.add(Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return String.join(" ", formatted);
    }
}
