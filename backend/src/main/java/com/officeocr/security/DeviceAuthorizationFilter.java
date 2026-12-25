package com.officeocr.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class DeviceAuthorizationFilter extends OncePerRequestFilter {

    private final DeviceAuthorizationService deviceAuthService;

    public DeviceAuthorizationFilter(DeviceAuthorizationService deviceAuthService) {
        this.deviceAuthService = deviceAuthService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!deviceAuthService.isAuthEnabled() || "OPTIONS".equalsIgnoreCase(request.getMethod())) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        if (path.startsWith("/api/health") || path.startsWith("/api/devices") || !path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }
        // Always allow local loopback management/client on the main office server PC
        String addr = request.getRemoteAddr();
        if ("127.0.0.1".equals(addr) || "0:0:0:0:0:0:0:1".equals(addr) || "::1".equals(addr)) {
            filterChain.doFilter(request, response);
            return;
        }
        String deviceId = request.getHeader("X-Device-Id");
        String deviceToken = request.getHeader("X-Device-Token");
        if (!deviceAuthService.isAuthorized(deviceId, deviceToken)) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":{\"code\":\"UNAUTHORIZED_DEVICE\",\"message\":\"This workstation is not authorized. Please enroll and approve this device on the main office server.\"}}");
            return;
        }
        filterChain.doFilter(request, response);
    }
}

