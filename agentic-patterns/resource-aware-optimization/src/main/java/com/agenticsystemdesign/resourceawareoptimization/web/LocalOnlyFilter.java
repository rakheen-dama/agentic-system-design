package com.agenticsystemdesign.resourceawareoptimization.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * A demo app with no login, on loopback. Loopback doesn't stop a page in the user's browser: under a rebound name it
 * reaches 127.0.0.1 too, and its requests then carry that name as their Host. So only this app's own address passes.
 * The other half, that a run takes JSON only (a cross-site form post needs no preflight), is in {@link QueueController}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LocalOnlyFilter extends OncePerRequestFilter {

    private final Set<String> hosts;

    LocalOnlyFilter(@Value("${server.port}") int port) {
        this.hosts = Set.of("127.0.0.1:" + port, "localhost:" + port);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!hosts.contains(String.valueOf(request.getHeader("Host")))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "local requests only");
            return;
        }
        chain.doFilter(request, response);
    }
}
