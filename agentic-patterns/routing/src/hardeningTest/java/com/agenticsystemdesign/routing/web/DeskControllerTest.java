package com.agenticsystemdesign.routing.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.routing.gateway.ModelException;
import com.agenticsystemdesign.routing.gateway.ScriptedModel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.02"})
@AutoConfigureMockMvc
class DeskControllerTest {

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ScriptedModel model;

    @Test
    void aRequestItCannotTakeIsA400AndReachesNoModel() {
        model.reset();
        for (String rest : new String[] {"\"message\": \" \"", "\"message\": \"" + "x".repeat(2_001) + "\"",
                "\"message\": \"Hi\", \"choice\": \"SPA\"", "\"message\": \"Hi\", \"budgetUsd\": 0",
                "\"message\": \"Hi\", \"budgetUsd\": \"NaN\""}) {
            assertThat(http.post().uri("/ask").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"member\": \"nadia\", " + rest + "}"))
                    .as(rest.substring(0, Math.min(60, rest.length()))).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(model.received()).isEmpty();
    }

    @Test
    void theReportRoutesEveryLabelledMessageAndCancelsNothing() {
        assertThat(http.post().uri("/demo/reset")).hasStatusOk();
        model.respondWith(request -> ScriptedModel.reply("{\"candidates\": [\"ROOM_HIRE\"]}"));

        assertThat(http.post().uri("/report?split=tuning")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.messages", n -> assertThat(n).isEqualTo(12))
                .hasPathSatisfying("$.matrix.ROOM_HIRE.ROOM_HIRE", n -> assertThat(n).isEqualTo(2))
                .hasPathSatisfying("$.byRule", n -> assertThat(n).isEqualTo(1))
                .hasPathSatisfying("$.guessed", n -> assertThat(n).isEqualTo(4));
        assertThat(http.get().uri("/bookings?member=nadia")).hasStatusOk().bodyText().doesNotContain("CANCELLED");

        model.respondWith(request -> ScriptedModel.reply("{\"choice\": \"ROOM_HIRE\"}"));
        assertThat(http.post().uri("/report?split=heldout&forced=true")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.guessed", n -> assertThat(n).as("asked the forced question").isEqualTo(8));
        model.respondWith(request -> {
            throw new ModelException(ModelException.Kind.REJECTED, "down", null);
        });
        assertThat(http.post().uri("/report?split=heldout")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.noAnswer", n -> assertThat(n).as("all but the two a rule takes").isEqualTo(18))
                .hasPathSatisfying("$.askedRight", n -> assertThat(n).isEqualTo(0));
        model.reset();
    }
}
