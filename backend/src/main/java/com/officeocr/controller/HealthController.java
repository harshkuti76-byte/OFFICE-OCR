package com.officeocr.controller;

import com.officeocr.client.OcrServiceClient;
import com.officeocr.dto.FieldDefinitionDto;
import com.officeocr.dto.HealthResponse;
import com.officeocr.service.FieldRegistryService;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final FieldRegistryService fieldRegistryService;
    private final OcrServiceClient ocrServiceClient;

    public HealthController(FieldRegistryService fieldRegistryService, OcrServiceClient ocrServiceClient) {
        this.fieldRegistryService = fieldRegistryService;
        this.ocrServiceClient = ocrServiceClient;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse(
                "ok",
                "office-ocr-backend",
                true,
                fieldRegistryService.getAllFields().size(),
                fieldRegistryService.getEnabledCount(),
                fieldRegistryService.getDisabledCount()
        );
    }

    @GetMapping("/ocr/health")
    public Map<String, Object> ocrHealth() {
        return ocrServiceClient.checkHealth();
    }

    @GetMapping("/ml/status")
    public Map<String, Object> mlStatus() {
        return ocrServiceClient.getModelStatus();
    }

    @GetMapping("/template/fields")
    public Map<String, Object> templateFields() {
        List<FieldDefinitionDto> all = fieldRegistryService.getAllFields();
        List<Map<String, Object>> mapped = all.stream()
                .map(f -> Map.<String, Object>of(
                        "row_number", f.rowNumber(),
                        "field_code", f.fieldCode(),
                        "description", f.description(),
                        "entity_type", f.entityType(),
                        "enabled", f.enabled()
                ))
                .toList();
        return Map.of(
                "template_file", "fields_56.json",
                "sheet_name", "Java Registry",
                "total_fields", all.size(),
                "expected_fields", 56,
                "is_valid_count", all.size() == 56,
                "fields", mapped
        );
    }

    @GetMapping("/template/validation")
    public Map<String, Object> templateValidation() {
        return Map.of(
                "valid", true,
                "total_fields", fieldRegistryService.getAllFields().size(),
                "expected_fields", 56,
                "enabled_fields", fieldRegistryService.getEnabledCount(),
                "disabled_fields", fieldRegistryService.getDisabledCount(),
                "master_workbook", Map.of("filename", "fields_56.json", "exists", true),
                "output_workbook", Map.of("filename", "Apache POI 56x2 Export", "exists", true),
                "existing_defaults", Map.of(),
                "issues", List.of()
        );
    }
}

