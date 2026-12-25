package com.officeocr.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/devices")
public class DeviceAuthorizationController {

    public record EnrollRequest(String deviceId, String deviceName) {}

    private final DeviceAuthorizationService service;

    public DeviceAuthorizationController(DeviceAuthorizationService service) {
        this.service = service;
    }

    @PostMapping("/enroll")
    public DeviceAuthorizationService.EnrollmentResult enroll(
            @RequestBody EnrollRequest body,
            HttpServletRequest request
    ) {
        String addr = request.getRemoteAddr();
        boolean isLoopback = "127.0.0.1".equals(addr) || "0:0:0:0:0:0:0:1".equals(addr) || "::1".equals(addr);
        return service.enroll(body.deviceId(), body.deviceName(), isLoopback);
    }

    @GetMapping
    public Map<String, Object> list(HttpServletRequest request) {
        requireLocalAdmin(request);
        List<Map<String, Object>> sanitized = service.listDevices().stream()
                .map(d -> Map.<String, Object>of(
                        "deviceId", d.deviceId(),
                        "deviceName", d.deviceName(),
                        "status", d.status(),
                        "createdAt", d.createdAt(),
                        "lastSeenAt", d.lastSeenAt()
                ))
                .toList();
        return Map.of("auth_enabled", service.isAuthEnabled(), "devices", sanitized);
    }

    @PostMapping("/{deviceId}/approve")
    public Map<String, Object> approve(@PathVariable String deviceId, HttpServletRequest request) {
        requireLocalAdmin(request);
        var updated = service.updateStatus(deviceId, "APPROVED");
        return Map.of("deviceId", updated.deviceId(), "status", updated.status());
    }

    @PostMapping("/{deviceId}/revoke")
    public Map<String, Object> revoke(@PathVariable String deviceId, HttpServletRequest request) {
        requireLocalAdmin(request);
        var updated = service.updateStatus(deviceId, "REVOKED");
        return Map.of("deviceId", updated.deviceId(), "status", updated.status());
    }

    private void requireLocalAdmin(HttpServletRequest request) {
        String addr = request.getRemoteAddr();
        boolean isLoopback = "127.0.0.1".equals(addr) || "0:0:0:0:0:0:0:1".equals(addr) || "::1".equals(addr);
        if (!isLoopback) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Device administration is restricted to the main office server.");
        }
    }
}

