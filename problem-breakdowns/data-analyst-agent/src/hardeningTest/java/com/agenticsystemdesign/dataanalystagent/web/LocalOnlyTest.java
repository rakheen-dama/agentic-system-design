package com.agenticsystemdesign.dataanalystagent.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** A page that reaches 127.0.0.1:8121 through DNS rebinding sends its own host name, and is refused. */
class LocalOnlyTest {

    @Test
    void aRequestForAnotherHostIsRefusedBeforeAnyController() throws Exception {
        for (String host : new String[] {"127.0.0.1:8121", "localhost:8121"}) {
            assertThat(status(host)).as(host).isEqualTo(200);
        }
        for (String host : new String[] {"rebound.example:8121", "127.0.0.1:9999", "localhost", "", null}) {
            assertThat(status(host)).as(String.valueOf(host)).isEqualTo(403);
        }
    }

    private static int status(String host) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/questions");
        request.setLocalPort(8121);
        if (host != null) {
            request.addHeader("Host", host);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new LocalOnlyFilter().doFilter(request, response, chain);
        return chain.getRequest() == null ? response.getStatus() : 200;
    }
}
