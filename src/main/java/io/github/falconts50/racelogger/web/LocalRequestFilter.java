package io.github.falconts50.racelogger.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Reject DNS-rebinding hosts and cross-site form mutations. No CORS is enabled. */
@Component
public final class LocalRequestFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Content-Security-Policy", "frame-ancestors 'none'");
        if (request.getRequestURI().startsWith("/api/") || request.getRequestURI().equals("/"))
            response.setHeader("Cache-Control", "no-store");
        String host = request.getHeader("Host");
        if (host == null || !host.matches("(?i)(localhost|127\\.0\\.0\\.1)(:[0-9]{1,5})?")) {
            response.sendError(403);
            return;
        }
        if (!request.getMethod().equals("GET") && !request.getMethod().equals("HEAD")
                && !"1".equals(request.getHeader("X-Race-Logger"))) {
            response.sendError(403);
            return;
        }
        chain.doFilter(request, response);
    }
}
