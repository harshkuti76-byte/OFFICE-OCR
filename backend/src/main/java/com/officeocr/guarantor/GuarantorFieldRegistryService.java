package com.officeocr.guarantor;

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

/**
 * Permanent registry of all 48 unique guarantor fields (G1, G2, G3 x 16 suffixes).
 * Kept cleanly isolated from the 56-field firm/proprietor registry to preserve zero regressions.
 */
@Service
public class GuarantorFieldRegistryService {

    public static final int EXPECTED_GUARANTOR_FIELD_COUNT = 48;
    public static final List<String> SUFFIXES = List.of(
            "NAME'", "FANAME'", "DOB'", "ADD'", "PAN'", "ADHAR'",
            "EMAILID'", "MOBNO'", "QUALIFICATION'", "BACKGROUND'",
            "CIBIL'", "CIBILDATE'", "CIBILBRIEF'",
            "CRIF'", "CRIFDATE'", "CRIFBRIEF'"
    );

    private final List<FieldDefinitionDto> allFields;
    private final Map<String, FieldDefinitionDto> byCode;

    public GuarantorFieldRegistryService(ObjectMapper objectMapper) {
        try (InputStream is = new ClassPathResource("guarantor_fields_48.json").getInputStream()) {
            List<FieldDefinitionDto> loaded = objectMapper.readValue(is, new TypeReference<>() {});
            if (loaded.size() != EXPECTED_GUARANTOR_FIELD_COUNT) {
                throw new IllegalStateException(
                        "Expected " + EXPECTED_GUARANTOR_FIELD_COUNT + " fields in guarantor_fields_48.json, found " + loaded.size()
                );
            }
            Set<String> seen = new HashSet<>();
            for (FieldDefinitionDto def : loaded) {
                if (!seen.add(def.fieldCode())) {
                    throw new IllegalStateException("Duplicate guarantor field code: " + def.fieldCode());
                }
            }
            this.allFields = Collections.unmodifiableList(loaded);
            this.byCode = loaded.stream().collect(Collectors.toUnmodifiableMap(FieldDefinitionDto::fieldCode, Function.identity()));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load guarantor_fields_48.json", ex);
        }
    }

    public List<FieldDefinitionDto> getAllFields() {
        return allFields;
    }

    public List<FieldDefinitionDto> getFieldsForGuarantor(int guarantorNumber) {
        String prefix = "G" + guarantorNumber;
        return allFields.stream().filter(f -> f.fieldCode().startsWith(prefix)).toList();
    }

    /** Returns the guarantor slots represented by the loaded registry in stable order. */
    public List<Integer> getGuarantorNumbers() {
        return allFields.stream()
                .map(FieldDefinitionDto::fieldCode)
                .filter(code -> code.length() > 2 && code.charAt(0) == 'G' && Character.isDigit(code.charAt(1)))
                .map(code -> Character.digit(code.charAt(1), 10))
                .distinct()
                .sorted()
                .toList();
    }

    public FieldDefinitionDto getDefinition(String fieldCode) {
        return byCode.get(com.officeocr.service.FieldRegistryService.canonicalKey(fieldCode) + "'");
    }

    public boolean isGuarantorField(String fieldCode) {
        return getDefinition(fieldCode) != null;
    }

    public Integer parseGuarantorNumberFromField(String fieldCode) {
        var definition = getDefinition(fieldCode);
        if (definition == null) {
            return null;
        }
        char c = definition.fieldCode().charAt(1);
        return (c == '1' || c == '2' || c == '3') ? (c - '0') : null;
    }
}

