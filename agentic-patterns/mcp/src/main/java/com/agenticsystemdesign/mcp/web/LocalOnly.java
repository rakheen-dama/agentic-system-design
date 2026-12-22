package com.agenticsystemdesign.mcp.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Only requests addressed to this machine by name. The host listens on 127.0.0.1, but a web page in the person's browser
 * can still reach it by DNS rebinding: its own name resolves to 127.0.0.1, and the browser sends that name as Host. Such
 * a page could otherwise approve a changed tool. (In production the person who approves signs in.)
 */
@Component
class LocalOnly extends OncePerRequestFilter {

    private static final Set<String> NAMES = Set.of("127.0.0.1", "localhost");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // getServerName() and getServerPort() are what the Host header says, or the server's own if there is none.
        if (!NAMES.contains(request.getServerName()) || request.getServerPort() != request.getLocalPort()) {
            response.sendError(421, "this host answers requests for 127.0.0.1 or localhost only");
            return;
        }
        chain.doFilter(request, response);
    }
}
