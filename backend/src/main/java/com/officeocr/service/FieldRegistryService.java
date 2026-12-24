package com.officeocr.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.officeocr.dto.FieldDefinitionDto;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class FieldRegistryService {

    public static final int EXPECTED_FIELD_COUNT = 56;
    public static final int EXPECTED_DISABLED_COUNT = 23;
    public static final int EXPECTED_ENABLED_COUNT = 33;
    public static final int EXPECTED_DIRECT_COUNT = 26;
    public static final int EXPECTED_CALCULATED_COUNT = 1;
    public static final int EXPECTED_DEFERRED_SUMMARY_COUNT = 6;

    private static final List<String> CANONICAL_ORDER = List.of(
            "BRNAME'", "REG'", "ZON'", "CROFFICER'", "BMANAGER'", "DUE DATE REVIEW'",
            "FNAME'", "FMOBNO'", "FEMAILID'", "FRADD'", "FFADD'", "FACTIVITY'",
            "FGST'", "FGSTDATE'", "FPAN'", "FUDYAM'", "FUDYAMDATE'",
            "LIGHTBILL'", "GPCB'", "FSSAI'",
            "FCCIBIL'", "FCDATE'", "FCBRIEF'", "FCRIF'", "FCRIFDATE'", "FCRIFBRIEF'", "FBACKGROUND'",
            "C.C.EXIS'", "C.C.PROP'", "T.L.EXIS'", "T.L.PROP'", "LIMIT'", "TOTALLIM'",
            "FEXISITNGLIM'", "FPROPLIM'", "GEXISTINGLIM'", "GPROPLIM'", "BOBRAT'", "BOBRATDATE'", "ROI'",
            "PROPNAME'", "PROPFANAME'", "PROPADD'", "PROPPAN'", "PROPDOB'", "PROPAGE'",
            "PROPADHAR'", "PROPQUALIFICATION'", "PROPEXPERIENCE'", "PROPBACKGROUND'",
            "PCIBIL'", "PCIBILDATE'", "PCIBILBRIEF'", "PCRIF'", "PCRIFDATE'", "PCRIFBRIEF'"
    );

    private static final Set<String> DEFERRED_SUMMARY_CODES = Set.of(
            "FCBRIEF'", "FCRIFBRIEF'", "FBACKGROUND'", "PROPBACKGROUND'", "PCIBILBRIEF'", "PCRIFBRIEF'"
    );

    private final List<FieldDefinitionDto> fields;
    private final Map<String, FieldDefinitionDto> byCode;
    private final Set<String> disabledCodes;

    public FieldRegistryService(ObjectMapper objectMapper) {
        try (InputStream is = new ClassPathResource("fields_56.json").getInputStream()) {
            List<FieldDefinitionDto> loaded = objectMapper.readValue(is, new TypeReference<>() {});
            if (loaded.size() != EXPECTED_FIELD_COUNT) {
                throw new IllegalStateException(
                        "Expected " + EXPECTED_FIELD_COUNT + " fields in fields_56.json, found " + loaded.size()
                );
            }
            Set<String> seenCodes = new HashSet<>();
            for (int i = 0; i < loaded.size(); i++) {
                FieldDefinitionDto def = loaded.get(i);
                if (def.rowNumber() != i + 1) {
                    throw new IllegalStateException("Row sequence mismatch at index " + i + ": row=" + def.rowNumber());
                }
                if (!seenCodes.add(def.fieldCode())) {
                    throw new IllegalStateException("Duplicate field code in fields_56.json: " + def.fieldCode());
                }
                if (!CANONICAL_ORDER.get(i).equals(def.fieldCode())) {
                    throw new IllegalStateException(
                            "Field order mismatch at row " + (i + 1) + ": expected "
                                    + CANONICAL_ORDER.get(i) + " but found " + def.fieldCode()
                    );
                }
            }
            long disabledCount = loaded.stream().filter(f -> !f.enabled()).count();
            if (disabledCount != EXPECTED_DISABLED_COUNT) {
                throw new IllegalStateException(
                        "Expected " + EXPECTED_DISABLED_COUNT + " disabled fields, found " + disabledCount
                );
            }
            this.fields = Collections.unmodifiableList(loaded);
            this.byCode = loaded.stream().collect(Collectors.toUnmodifiableMap(FieldDefinitionDto::fieldCode, Function.identity()));
            this.disabledCodes = loaded.stream()
                    .filter(f -> !f.enabled())
                    .map(FieldDefinitionDto::fieldCode)
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load fields_56.json", ex);
        }
    }

    public List<FieldDefinitionDto> getAllFields() {
        return fields;
    }

    public static String canonicalKey(String key) {
        if (key == null) return "";
        return java.text.Normalizer.normalize(key, java.text.Normalizer.Form.NFKC)
                .replaceAll("[\\p{Z}\\p{Cf}\\s]", "").replaceFirst("['’‘]+$", "")
                .toUpperCase(java.util.Locale.ROOT);
    }

    public FieldDefinitionDto getDefinition(String fieldCode) {
        return byCode.get(canonicalKey(fieldCode) + "'");
    }

    public boolean isDisabled(String fieldCode) {
        return disabledCodes.contains(fieldCode);
    }

    public boolean isDeferredSummary(String fieldCode) {
        return DEFERRED_SUMMARY_CODES.contains(fieldCode);
    }

    public boolean isSummaryField(String fieldCode) {
        return DEFERRED_SUMMARY_CODES.contains(fieldCode);
    }

    public Set<String> getSummaryCodes() {
        return DEFERRED_SUMMARY_CODES;
    }

    public long getSummaryCount() {
        return DEFERRED_SUMMARY_CODES.size();
    }

    public boolean isCalculated(String fieldCode) {
        return "PROPAGE'".equals(fieldCode);
    }

    public long getEnabledCount() {
        return fields.stream().filter(FieldDefinitionDto::enabled).count();
    }

    public long getDisabledCount() {
        return disabledCodes.size();
    }

    public long getDeferredSummaryCount() {
        return DEFERRED_SUMMARY_CODES.size();
    }

    public long getCalculatedCount() {
        return EXPECTED_CALCULATED_COUNT;
    }

    public long getDirectCount() {
        return EXPECTED_DIRECT_COUNT;
    }
}
