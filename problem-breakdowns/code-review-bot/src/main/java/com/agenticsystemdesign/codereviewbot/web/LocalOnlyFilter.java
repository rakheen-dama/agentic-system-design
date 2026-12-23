package com.agenticsystemdesign.codereviewbot.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The app has no logins, so it answers only to its own address. Binding to loopback keeps other machines out; checking
 * the Host header keeps out a web page whose name was re-pointed at 127.0.0.1.
 */
@Component
class LocalOnlyFilter extends OncePerRequestFilter {

    private static final Set<String> LOCAL = Set.of("localhost", "127.0.0.1", "[::1]");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (LOCAL.contains(request.getServerName())) {
            chain.doFilter(request, response);
        } else {
            response.sendError(421, "this app only answers on localhost");
        }
    }
}
