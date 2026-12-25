package com.officeocr.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Administrator-approved device enrollment & authorization registry for Office LAN clients.
 * Stores SHA-256 token hashes in <storageDir>/configuration/devices.json (never plaintext tokens).
 */
@Service
public class DeviceAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(DeviceAuthorizationService.class);
    private static final SecureRandom RNG = new SecureRandom();

    public record EnrolledDevice(
            String deviceId,
            String deviceName,
            String tokenHash,
            String status, // PENDING, APPROVED, REVOKED
            String createdAt,
            String lastSeenAt
    ) {}

    public record EnrollmentResult(
            String deviceId,
            String status,
            String deviceToken,
            String message
    ) {}

    private final Map<String, EnrolledDevice> devices = new ConcurrentHashMap<>();
    private final Path devicesFile;
    private final ObjectMapper mapper = new ObjectMapper();
    private final boolean authEnabled;

    public DeviceAuthorizationService(
            @Value("${officeocr.storage-dir:../storage}") String storageDir,
            @Value("${officeocr.device-auth.enabled:false}") boolean authEnabled
    ) {
        this.authEnabled = authEnabled;
        this.devicesFile = Path.of(storageDir).toAbsolutePath().normalize()
                .resolve("configuration").resolve("devices.json");
        loadFromDisk();
    }

    public boolean isAuthEnabled() {
        return authEnabled;
    }

    public EnrollmentResult enroll(String deviceId, String deviceName, boolean isLoopback) {
        if (deviceId == null || deviceId.isBlank() || deviceId.length() > 128) {
            throw new IllegalArgumentException("Valid deviceId is required");
        }
        String cleanId = deviceId.trim();
        String cleanName = (deviceName == null || deviceName.isBlank()) ? "Office Workstation" : deviceName.trim();
        byte[] raw = new byte[32];
        RNG.nextBytes(raw);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        String hash = sha256(rawToken);
        String now = Instant.now().toString();
        String initialStatus = isLoopback ? "APPROVED" : "PENDING";

        EnrolledDevice existing = devices.get(cleanId);
        if (existing != null && "APPROVED".equals(existing.status())) {
            initialStatus = "APPROVED";
        }
        EnrolledDevice dev = new EnrolledDevice(cleanId, cleanName, hash, initialStatus,
                existing != null ? existing.createdAt() : now, now);
        devices.put(cleanId, dev);
        saveToDisk();
        String msg = "APPROVED".equals(initialStatus)
                ? "Device enrolled and authorized."
                : "Enrollment requested. Administrator approval is required on the main office server.";
        return new EnrollmentResult(cleanId, initialStatus, rawToken, msg);
    }

    public boolean isAuthorized(String deviceId, String rawToken) {
        if (!authEnabled) return true;
        if (deviceId == null || deviceId.isBlank() || rawToken == null || rawToken.isBlank()) return false;
        EnrolledDevice dev = devices.get(deviceId.trim());
        if (dev == null || !"APPROVED".equals(dev.status())) return false;
        boolean match = MessageDigest.isEqual(
                dev.tokenHash().getBytes(StandardCharsets.UTF_8),
                sha256(rawToken).getBytes(StandardCharsets.UTF_8)
        );
        if (match) {
            devices.put(dev.deviceId(), new EnrolledDevice(
                    dev.deviceId(), dev.deviceName(), dev.tokenHash(), dev.status(), dev.createdAt(), Instant.now().toString()
            ));
        }
        return match;
    }

    public EnrolledDevice updateStatus(String deviceId, String newStatus) {
        EnrolledDevice dev = devices.get(deviceId);
        if (dev == null) throw new IllegalArgumentException("Unknown deviceId: " + deviceId);
        EnrolledDevice updated = new EnrolledDevice(
                dev.deviceId(), dev.deviceName(), dev.tokenHash(), newStatus, dev.createdAt(), Instant.now().toString()
        );
        devices.put(deviceId, updated);
        saveToDisk();
        return updated;
    }

    public Collection<EnrolledDevice> listDevices() {
        return devices.values();
    }

    private void loadFromDisk() {
        if (!Files.exists(devicesFile)) return;
        try {
            Map<String, EnrolledDevice> loaded = mapper.readValue(devicesFile.toFile(), new TypeReference<>() {});
            if (loaded != null) devices.putAll(loaded);
        } catch (IOException ex) {
            log.warn("Unable to load devices registry: {}", ex.getMessage());
        }
    }

    private synchronized void saveToDisk() {
        try {
            Files.createDirectories(devicesFile.getParent());
            Path tmp = devicesFile.resolveSibling("devices.json.tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), devices);
            Files.move(tmp, devicesFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            log.warn("Unable to persist devices registry: {}", ex.getMessage());
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}

