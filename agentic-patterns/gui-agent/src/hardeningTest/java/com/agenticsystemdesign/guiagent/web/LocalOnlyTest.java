package com.agenticsystemdesign.guiagent.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.Browsers;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.site.MealRound;
import com.agenticsystemdesign.guiagent.site.MealSite;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

/**
 * The app answers only on its own loopback address: a page that reaches 127.0.0.1:8115 through DNS rebinding sends its
 * own host name, and is refused before any controller sees it, the approval of a card included.
 */
class LocalOnlyTest {

    @Test
    void aRequestForAnotherHostIsRefusedBeforeAnyController() throws Exception {
        for (String host : new String[] {"127.0.0.1:8115", "localhost:8115"}) {
            assertThat(status(host)).as(host).isEqualTo(200);
        }
        for (String host : new String[] {"rebound.example:8115", "127.0.0.1:9999", "localhost", "", null}) {
            assertThat(status(host)).as(String.valueOf(host)).isEqualTo(403);
        }
    }

    @Test
    void oneLookBrowserAtATime() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Browsers slow = name -> {
            started.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new Browser() {
                public int open(String url) { return 200; }
                public Look look() { return new Look(url(), "Today", List.of(), List.of(), null); }
                public Pressed press(int number, boolean guarded) { throw new AssertionError("never pressed"); }
                public void close() { }
                private String url() { return "http://127.0.0.1:8116/"; }
            };
        };
        try (MealSite site = new MealSite(new MealRound(), 0, "http://127.0.0.1:1/")) {
            DemoController demo = new DemoController(new MealRound(), site, slow);
            CompletableFuture<?> first = CompletableFuture.runAsync(() -> demo.look(new DemoController.LookAt("/")));
            started.await();
            try {
                CompletableFuture<?> second = CompletableFuture.runAsync(() -> demo.look(new DemoController.LookAt("/")));
                assertThatThrownBy(() -> second.get(5, TimeUnit.SECONDS)).as("refused, not started")
                        .isInstanceOf(ExecutionException.class).cause().isInstanceOf(ResponseStatusException.class)
                        .satisfies(busy -> assertThat(((ResponseStatusException) busy).getStatusCode())
                                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
            } finally {
                release.countDown();
            }
            first.join();
            assertThat(demo.look(new DemoController.LookAt("/")).get("page")).asString().contains("Today");
        }
    }

    private static int status(String host) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/cards/abc");
        request.setLocalPort(8115);
        if (host != null) {
            request.addHeader("Host", host);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        new LocalOnlyFilter().doFilter(request, response, chain);
        return chain.getRequest() == null ? response.getStatus() : 200;
    }
}
