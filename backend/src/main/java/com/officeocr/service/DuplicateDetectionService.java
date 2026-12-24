package com.officeocr.service;

import com.officeocr.entity.ProcessingSession;
import com.officeocr.entity.UploadedDocument;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class DuplicateDetectionService {

    public String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public String sha256String(String input) {
        return sha256Hex(input.getBytes(StandardCharsets.UTF_8));
    }

    public Optional<UploadedDocument> findDuplicate(ProcessingSession session, String sha256) {
        return session.getDocuments().stream()
                .filter(d -> sha256.equals(d.getSha256()))
                .findFirst();
    }
}

