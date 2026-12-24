package com.officeocr.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FieldDefinitionDto(
        int rowNumber,
        String fieldCode,
        String description,
        String entityType,
        boolean enabled,
        String semanticField,
        String dataType,
        Integer processingPhase,
        String extractionStrategy,
        List<String> sources,
        List<String> aliases,
        List<String> validationRules
) {
    public FieldDefinitionDto(
            int rowNumber,
            String fieldCode,
            String description,
            String entityType,
            boolean enabled
    ) {
        this(rowNumber, fieldCode, description, entityType, enabled, null, "TEXT", enabled ? 4 : 0,
                enabled ? "DIRECT" : "DISABLED", List.of(), List.of(), List.of());
    }
}
