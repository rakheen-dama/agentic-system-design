package com.agenticsystemdesign.memory.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** A page in the user's browser gets nowhere: rebound, it sends its own host name; posting straight, it can't send JSON. */
class LocalOnlyTest {

    @Test
    void aRequestForAnotherHostIsRefusedBeforeAnyController() throws Exception {
        for (String host : new String[] {"127.0.0.1:8122", "localhost:8122"}) {
            assertThat(status("GET", host, null)).as(host).isEqualTo(200);
        }
        for (String host : new String[] {"rebound.example:8122", "127.0.0.1:9999", "localhost", "", null}) {
            assertThat(status("GET", host, null)).as(String.valueOf(host)).isEqualTo(403);
            assertThat(status("POST", host, "application/json")).as(String.valueOf(host)).isEqualTo(403);
        }
    }

    @Test
    void aPostThatIsNotJsonIsRefusedAlsoWithoutABody() throws Exception {
        for (String type : new String[] {"application/json", "application/json;charset=UTF-8"}) {
            assertThat(status("POST", "127.0.0.1:8122", type)).as(type).isEqualTo(200);
        }
        for (String type : new String[] {null, "", "text/plain", "application/x-www-form-urlencoded", "*/*", "json"}) {
            assertThat(status("POST", "127.0.0.1:8122", type)).as(String.valueOf(type)).isEqualTo(415);
        }
    }

    private static int status(String method, String host, String contentType) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/reset");
        request.setLocalPort(8122);
        request.setContentType(contentType);
        if (host != null) {
            request.addHeader("Host", host);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new LocalOnlyFilter().doFilter(request, response, chain);
        return chain.getRequest() == null ? response.getStatus() : 200;
    }
}
