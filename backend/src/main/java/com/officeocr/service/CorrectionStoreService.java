package com.officeocr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.officeocr.config.AppProperties;
import com.officeocr.entity.EmployeeCorrection;
import com.officeocr.entity.ProcessingSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Persists employee verification and correction events locally (Phase 5 audit & future training readiness).
 * Sensitive identifiers (PAN, Aadhaar) are masked before writing to auxiliary JSONL logs.
 */
@Service
public class CorrectionStoreService {

    private static final Logger log = LoggerFactory.getLogger(CorrectionStoreService.class);

    private final Path storeFile;
    private final ObjectMapper objectMapper;
    private final Object writeLock = new Object();

    @Autowired
    public CorrectionStoreService(AppProperties appProperties, ObjectMapper objectMapper) {
        this(Paths.get(appProperties.storageDir(), "corrections", "corrections.jsonl"), objectMapper);
    }

    public CorrectionStoreService(Path storeFile) {
        this(storeFile, new ObjectMapper());
    }

    public CorrectionStoreService() {
        this(Paths.get("storage", "corrections", "corrections.jsonl"), new ObjectMapper());
    }

    private CorrectionStoreService(Path storeFile, ObjectMapper objectMapper) {
        this.storeFile = storeFile;
        this.objectMapper = objectMapper;
    }

    public void recordCorrection(ProcessingSession session, EmployeeCorrection correction) {
        if (correction == null) return;
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("sessionId", session != null ? session.getSessionId() : null);
        record.put("timestamp", correction.correctedAt());
        record.put("fieldCode", correction.fieldCode());
        record.put("documentType", correction.documentType());
        record.put("previousValue", maskSensitive(correction.fieldCode(), correction.previousValue()));
        record.put("correctedValue", maskSensitive(correction.fieldCode(), correction.correctedValue()));
        record.put("correctionReason", correction.correctionReason());
        record.put("sourceEvidence", maskSensitiveText(correction.sourceEvidence()));
        record.put("extractionVersion", correction.extractionVersion());
        record.put("approvedForTraining", correction.approvedForTraining());

        synchronized (writeLock) {
            try {
                if (storeFile.getParent() != null) {
                    Files.createDirectories(storeFile.getParent());
                }
                String line = objectMapper.writeValueAsString(record) + System.lineSeparator();
                Files.writeString(storeFile, line, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ex) {
                log.warn("Failed to append employee correction log to {}: {}", storeFile, ex.getMessage());
            }
        }
    }

    public List<EmployeeCorrection> getSessionCorrections(ProcessingSession session) {
        return session == null ? List.of() : List.copyOf(session.getCorrections());
    }

    public Path getStoreFile() {
        return storeFile;
    }

    static String maskSensitive(String fieldCode, String value) {
        if (value == null || value.isBlank()) return value;
        String code = fieldCode == null ? "" : fieldCode.toUpperCase(Locale.ROOT);
        String trimmed = value.trim();
        if (code.contains("PAN") && trimmed.length() >= 10) {
            return trimmed.substring(0, 2) + "******" + trimmed.substring(trimmed.length() - 2);
        }
        if (code.contains("ADHAR")) {
            String digits = trimmed.replaceAll("\\s+", "");
            if (digits.length() >= 4) {
                return "XXXX XXXX " + digits.substring(digits.length() - 4);
            }
        }
        return trimmed;
    }

    static String maskSensitiveText(String text) {
        if (text == null) return null;
        String masked = text.replaceAll("\\b([A-Z]{2})[A-Z]{3}[0-9]{4}([A-Z])\\b", "$1*******$2");
        return masked.replaceAll("\\b\\d{4}[\\s-]?\\d{4}[\\s-]?(\\d{4})\\b", "XXXX XXXX $1");
    }
}

