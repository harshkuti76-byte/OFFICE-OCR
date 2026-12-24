package com.officeocr.dto;

public record HealthResponse(
        String status,
        String service,
        boolean offlineOnly,
        int totalFields,
        long enabledFields,
        long disabledFields
) {}

