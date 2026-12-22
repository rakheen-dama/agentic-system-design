package com.agenticsystemdesign.guiagent.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses every request whose {@code Host} isn't this app's own loopback address. A web page can reach 127.0.0.1:8115
 * by DNS rebinding, but it sends its own host name, so it never gets to a controller: not to a task, not to a card.
 * This matters here because the agent itself browses pages, and the approval of a card is the guarantee's last line.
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
