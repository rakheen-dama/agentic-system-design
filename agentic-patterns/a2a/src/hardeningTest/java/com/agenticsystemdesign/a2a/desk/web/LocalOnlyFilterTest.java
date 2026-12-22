package com.agenticsystemdesign.a2a.desk.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** A page in the user's browser can't book a lunch: by DNS rebinding, or by a cross-site POST. */
class LocalOnlyFilterTest {

    private static int status(String host, int port, String origin) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/lunches");
        request.setServerName(host);
        request.setServerPort(port); // what the Host header says
        request.setLocalPort(8113); // where the request really arrived
        if (origin != null) {
            request.addHeader("Origin", origin);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new LocalOnlyFilter().doFilter(request, response, chain);
        assertThat(chain.getRequest() != null).as("passed on").isEqualTo(response.getStatus() == 200);
        return response.getStatus();
    }

    @Test
    void onlyLocalHostsAndOriginsReachTheDesk() throws Exception {
        assertThat(status("127.0.0.1", 8113, null)).isEqualTo(200); // curl, demo.sh
        assertThat(status("localhost", 8113, "http://localhost:8113")).isEqualTo(200);
        assertThat(status("evil.example", 8113, null)).as("DNS rebinding").isEqualTo(403);
        assertThat(status("127.0.0.1", 80, null)).as("another port in the Host").isEqualTo(403);
        assertThat(status("127.0.0.1", 8113, "https://evil.example")).as("a cross-site POST").isEqualTo(403);
        assertThat(status("127.0.0.1", 8113, "null")).as("a sandboxed page").isEqualTo(403);
    }
}
