package com.officeocr.service;

import com.officeocr.config.AppProperties;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class DocumentValidationService {

    private static final Map<String, String> ALLOWED_EXTENSIONS = Map.ofEntries(
            Map.entry(".pdf", "PDF"),
            Map.entry(".jpg", "JPG"),
            Map.entry(".jpeg", "JPEG"),
            Map.entry(".png", "PNG"),
            Map.entry(".tiff", "TIFF"),
            Map.entry(".bmp", "BMP"),
            Map.entry(".txt", "TXT"),
            Map.entry(".html", "HTML"),
            Map.entry(".htm", "HTML"),
            Map.entry(".docx", "DOCX"),
            Map.entry(".xls", "XLS"),
            Map.entry(".xlsx", "XLSX")
    );

    private final long maxFileBytes;

    public DocumentValidationService(AppProperties properties) {
        this.maxFileBytes = (long) properties.maxFileSizeMb() * 1024L * 1024L;
    }

    public String validateExtension(String filename) {
        int dot = filename.lastIndexOf('.');
        String ext = dot >= 0 ? filename.substring(dot).toLowerCase(Locale.ROOT) : "";
        if (!ALLOWED_EXTENSIONS.containsKey(ext)) {
            throw new IllegalArgumentException("Unsupported file extension: " + ext);
        }
        return ext;
    }

    public String getFileType(String ext) {
        return ALLOWED_EXTENSIONS.getOrDefault(ext, "UNKNOWN");
    }

    public void validateSize(byte[] data, String filename) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("Uploaded file '" + filename + "' is empty");
        }
        if (data.length > maxFileBytes) {
            throw new IllegalArgumentException("File '" + filename + "' exceeds maximum allowed size");
        }
    }

    public void validateSignature(String ext, byte[] data, String filename) {
        if (".pdf".equals(ext) && !startsWith(data, new byte[]{'%', 'P', 'D', 'F', '-'})) {
            throw new IllegalArgumentException("Invalid PDF signature for '" + filename + "'");
        }
        if ((".jpg".equals(ext) || ".jpeg".equals(ext)) && !startsWith(data, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})) {
            throw new IllegalArgumentException("Invalid JPEG signature for '" + filename + "'");
        }
        if (".png".equals(ext) && !startsWith(data, new byte[]{(byte) 0x89, 'P', 'N', 'G'})) {
            throw new IllegalArgumentException("Invalid PNG signature for '" + filename + "'");
        }
        if (".bmp".equals(ext) && !startsWith(data, new byte[]{'B', 'M'})) {
            throw new IllegalArgumentException("Invalid BMP signature for '" + filename + "'");
        }
        if ((".docx".equals(ext) || ".xlsx".equals(ext)) && !startsWith(data, new byte[]{'P', 'K', 0x03, 0x04})) {
            throw new IllegalArgumentException("Invalid OOXML signature for '" + filename + "'");
        }
        if (".html".equals(ext) || ".htm".equals(ext)) {
            if (startsWith(data, new byte[]{'%', 'P', 'D', 'F', '-'})
                    || startsWith(data, new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF})
                    || startsWith(data, new byte[]{(byte) 0x89, 'P', 'N', 'G'})
                    || startsWith(data, new byte[]{'P', 'K', 0x03, 0x04})
                    || startsWith(data, new byte[]{'M', 'Z'})) {
                throw new IllegalArgumentException("Binary file disguised as HTML/HTM: '" + filename + "'");
            }
            boolean hasUtf16Bom = startsWith(data, new byte[]{(byte) 0xFE, (byte) 0xFF})
                    || startsWith(data, new byte[]{(byte) 0xFF, (byte) 0xFE});
            if (!hasUtf16Bom) {
                int scan = Math.min(data.length, 4096);
                for (int i = 0; i < scan; i++) {
                    if (data[i] == 0x00) {
                        throw new IllegalArgumentException("Binary content detected in HTML/HTM file '" + filename + "'");
                    }
                }
            }
        }
    }

    private boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) {
            if (data[i] != prefix[i]) return false;
        }
        return true;
    }
}

