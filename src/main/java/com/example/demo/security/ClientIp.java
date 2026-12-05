package com.example.demo.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Client address used as a rate-limit key. Uses the servlet remote address; behind a reverse proxy configure
 * server.forward-headers-strategy so that it reflects the real client.
 */
public final class ClientIp {
    private ClientIp() {}

    public static String of(HttpServletRequest request) {
        return request == null ? "unknown" : request.getRemoteAddr();
    }

    public static String current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return of(attrs.getRequest());
        }
        return "unknown";
    }
}
