package com.agenticsystemdesign.exceptionhandlingrecovery.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** No sign-in here, so only this machine may start, call off or reset anything; a page in its browser may not. */
class LocalOnlyFilterTest {

    @Test
    void onlyLocalHostsAndOriginsGetThrough() throws Exception {
        assertThat(status("127.0.0.1", null)).isEqualTo(200);                   // curl, demo.sh
        assertThat(status("localhost", "http://localhost:28237")).isEqualTo(200);
        assertThat(status("evil.example", null)).isEqualTo(403);                // DNS rebinding
        assertThat(status("127.0.0.1", "https://evil.example")).isEqualTo(403); // a cross-site form POST
        assertThat(status("127.0.0.1", "null")).isEqualTo(403);                 // a sandboxed page
    }

    private static int status(String host, String origin) throws Exception {
        var request = new MockHttpServletRequest("POST", "/demo/reset");
        request.setServerName(host);
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        new LocalOnlyFilter().doFilter(request, response, chain);
        assertThat(chain.getRequest() != null).as("reached the app").isEqualTo(response.getStatus() == 200);
        return response.getStatus();
    }
}
