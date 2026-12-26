package com.agenticsystemdesign.memory.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses every request whose {@code Host} isn't this app's own loopback address, and every POST that isn't JSON. A web
 * page can reach this port through DNS rebinding, but then it sends its own host name; it can also post a form
 * straight to 127.0.0.1, but not JSON. So no page gets to read a customer's file or to have a subject forgotten.
 */
@Component
class LocalOnlyFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        int port = request.getLocalPort();
        if (!Set.of("127.0.0.1:" + port, "localhost:" + port).contains(String.valueOf(request.getHeader("Host")))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "this app answers on 127.0.0.1:" + port + " only");
            return;
        }
        String type = String.valueOf(request.getContentType()).split(";")[0].strip();
        if (!request.getMethod().equals("GET") && !type.equalsIgnoreCase("application/json")) {
            response.sendError(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "send application/json");
            return;
        }
        chain.doFilter(request, response);
    }
}
