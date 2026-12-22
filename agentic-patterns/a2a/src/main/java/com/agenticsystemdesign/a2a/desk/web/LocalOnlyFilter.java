package com.agenticsystemdesign.a2a.desk.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The hall's desk has no sign-in and books lunches with another organisation. Loopback alone doesn't stop a page in the
 * user's browser: by DNS rebinding it reaches 127.0.0.1 under its own name, which the Host header then carries. So the
 * Host must be this machine at the port the request came in on, and a browser page's Origin must be local too.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LocalOnlyFilter extends OncePerRequestFilter {

    private static final Set<String> LOCAL = Set.of("localhost", "127.0.0.1");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (!LOCAL.contains(request.getServerName()) || request.getServerPort() != request.getLocalPort()
                || origin != null && !localOrigin(origin)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "local requests only");
            return;
        }
        chain.doFilter(request, response);
    }

    private static boolean localOrigin(String origin) {
        try {
            String host = URI.create(origin).getHost();
            return host != null && LOCAL.contains(host);
        } catch (IllegalArgumentException e) {
            return false; // includes "null", sent by sandboxed pages and file:// documents
        }
    }
}
