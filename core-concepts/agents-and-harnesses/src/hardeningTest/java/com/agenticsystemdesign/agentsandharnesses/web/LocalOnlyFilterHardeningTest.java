package com.agenticsystemdesign.agentsandharnesses.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Hardening, not the lesson. A page on another site can't drive the demo's bodyless POSTs (the reaper, the probe, a teammate's edit). */
class LocalOnlyFilterHardeningTest {

    private static int status(String host, String origin) throws Exception {
        var request = new MockHttpServletRequest("POST", "/sandbox/probe");
        request.setServerName(host);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        var response = new MockHttpServletResponse();
        new LocalOnlyFilter().doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void onlyLocalHostsAndOriginsGetThrough() throws Exception {
        assertThat(status("127.0.0.1", null)).isEqualTo(200);                       // curl, demo.sh
        assertThat(status("localhost", "http://localhost:8084")).isEqualTo(200);
        assertThat(status("127.0.0.1", "https://evil.example")).isEqualTo(403);     // cross-site form POST
        assertThat(status("rebound.example", null)).isEqualTo(403);                 // DNS rebinding
    }
}
