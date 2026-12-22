package com.agenticsystemdesign.resourceawareoptimization.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.agenticsystemdesign.resourceawareoptimization.gateway.ModelGateway;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Price;
import com.agenticsystemdesign.resourceawareoptimization.gateway.Retry;
import com.agenticsystemdesign.resourceawareoptimization.gateway.ScriptedModel;
import com.agenticsystemdesign.resourceawareoptimization.orders.OrderBook;
import com.agenticsystemdesign.resourceawareoptimization.queue.QueueRunner;
import com.agenticsystemdesign.resourceawareoptimization.queue.Tiers;
import com.agenticsystemdesign.resourceawareoptimization.read.OrderReader;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.run.Runs;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

/**
 * A run spends the queue's budget, real money with the Claude tier. The app has no login and listens on loopback, which
 * doesn't stop a page in the user's browser from posting to it: a form post needs no preflight, and a page on a
 * rebound name reaches 127.0.0.1 too. So a run takes JSON only, and any other Host than this app's own is refused.
 */
class LocalOnlyTest {

    private final ScriptedModel model = new ScriptedModel();
    private final MockMvc mvc = app();

    @Test
    void aRunPostedFromAnotherSiteIsRefusedAndCallsNoModel() throws Exception {
        assertThat(status(run("evil.example"))).as("a page on a rebound name").isEqualTo(403);
        assertThat(status(run("127.0.0.1:9999"))).as("another app's port").isEqualTo(403);
        assertThat(status(post("/queue/run").header("Host", "127.0.0.1:8097")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("policy", "FAST_ONLY")))
                .as("a cross-site form post").isEqualTo(415);
        assertThat(status(post("/queue/run?policy=FAST_ONLY").header("Host", "localhost:8097")))
                .as("parameters in the URL, no body").isEqualTo(415);
        assertThat(model.received()).isEmpty();

        assertThat(status(run("127.0.0.1:8097"))).isEqualTo(200);
        assertThat(status(run("localhost:8097"))).isEqualTo(200);
        assertThat(model.received()).hasSize(24);
    }

    private static MockHttpServletRequestBuilder run(String host) {
        return post("/queue/run").header("Host", host).contentType(MediaType.APPLICATION_JSON)
                .content("{\"policy\": \"FAST_ONLY\"}");
    }

    /** As if it came in on the app's port, 8097. */
    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(sent -> {
            sent.setLocalPort(8097);
            return sent;
        })).andReturn().getResponse().getStatus();
    }

    private MockMvc app() {
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        Tiers tiers = new Tiers(List.of(new Tier(Tier.Id.FAST, gateway, false, 300, 0.0)));
        QueueController controller = new QueueController(new OrderBook(JsonMapper.builder().build()),
                new Runs(0.008, 48), tiers, new QueueRunner(tiers, new OrderReader()));
        return MockMvcBuilders.standaloneSetup(controller).addFilters(new LocalOnlyFilter()).build();
    }
}
