package com.agenticsystemdesign.contextengineering.web;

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
 * A demo app with no authentication, bound to loopback. Loopback alone doesn't stop a web page in the user's
 * browser from posting to it: a cross-site form POST needs no preflight, and several endpoints here take no body
 * ({@code /demo/reset} wipes the database; {@code .../end} and {@code .../compact} make model calls). So every
 * request must name a local host (stops DNS rebinding), and a request from a browser page must come from a local
 * origin (browsers send {@code Origin} on every cross-site POST). demo.http and curl send no Origin and pass.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LocalOnlyFilter extends OncePerRequestFilter {

    private static final Set<String> LOCAL = Set.of("localhost", "127.0.0.1", "[::1]", "::1");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String origin = request.getHeader("Origin");
        if (!LOCAL.contains(request.getServerName()) || (origin != null && !localOrigin(origin))) {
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
