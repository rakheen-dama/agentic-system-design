package com.agenticsystemdesign.quarantinedreader.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses every request whose {@code Host} isn't this app's own loopback address. A web page can reach 127.0.0.1:8123
 * by DNS rebinding, but it sends its own host name, so it never gets to a controller: it can't read a letter, click one
 * of Orla's cards or type an account.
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
        chain.doFilter(request, response);
    }
}
