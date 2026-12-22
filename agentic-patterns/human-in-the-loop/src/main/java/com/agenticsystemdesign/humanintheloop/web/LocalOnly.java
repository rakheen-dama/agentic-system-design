package com.agenticsystemdesign.humanintheloop.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Answers to this machine's names for the app only. A page in a browser can point a name of its own at 127.0.0.1 (DNS
 * rebinding), and its requests then carry that name. A request without a Host header doesn't come from a browser.
 */
@Component
class LocalOnly extends OncePerRequestFilter {

    private final Set<String> hosts;

    LocalOnly(@Value("${server.port}") int port) {
        this.hosts = Set.of("127.0.0.1:" + port, "localhost:" + port);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String host = request.getHeader(HttpHeaders.HOST);
        if (host != null && !hosts.contains(host)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "this app answers to " + hosts + " only");
            return;
        }
        chain.doFilter(request, response);
    }
}
