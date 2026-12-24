package com.officeocr.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "officeocr")
public record AppProperties(
        String storageDir,
        int maxFileSizeMb,
        int maxFilesPerSession,
        OcrServiceProperties ocrService,
        CorsProperties cors
) {
    public record OcrServiceProperties(
            String baseUrl,
            int connectTimeoutMs,
            int requestTimeoutMs,
            int maxRetries
    ) {}

    public record CorsProperties(List<String> allowedOrigins) {}
}

