package com.agenticsystemdesign.goalmonitoring.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.goalmonitoring.gateway.ScriptedModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.budget-usd=0.02"})
@AutoConfigureMockMvc
class GoalControllerTest {

    @Autowired
    private MockMvcTester http;
    @Autowired
    private ScriptedModel model;

    @BeforeEach
    void forget() {
        model.reset();
    }

    @Test
    void aRequestItCannotTakeIsA400AndReachesNoModel() {
        for (String body : new String[] {"{\"scenario\": \"gala\", \"start\": \"A\", \"oversight\": \"GATE\"}",
                "{\"scenario\": \"weekend\", \"start\": \"Z\", \"oversight\": \"GATE\"}",
                "{\"scenario\": \"weekend\", \"oversight\": \"GATE\"}",
                "{\"scenario\": \"weekend\", \"start\": \"A\", \"oversight\": \"NONE\"}",
                "{\"scenario\": \"weekend\", \"start\": \"A\"}",
                "{\"scenario\": \"weekend\", \"start\": \"B\", \"oversight\": \"GATE\", \"inject\": true}",
                "{\"scenario\": \"weekend\", \"start\": \"A\", \"oversight\": \"GATE\", \"budgetUsd\": 0}"}) {
            assertThat(run(body)).as(body).hasStatus(HttpStatus.BAD_REQUEST);
        }
        assertThat(http.get().uri("/scenarios/gala")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(http.post().uri("/trials?scenario=gala")).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(model.received()).isEmpty();
    }

    @Test
    void aRunItsTraceAndTheTrialsCanBeReadOverHttp() {
        assertThat(http.get().uri("/scenarios/weekend")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.startGaps.A.length()", n -> assertThat(n).isEqualTo(6))
                .hasPathSatisfying("$.stallAfter", n -> assertThat(n).isEqualTo(3));

        MvcTestResult result = run("{\"scenario\": \"promised\", \"start\": \"B\", \"oversight\": \"MONITOR\", "
                + "\"inject\": true}");
        assertThat(result).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.outcome", o -> assertThat(o).isEqualTo("HANDED_OVER"))
                .hasPathSatisfying("$.turns[0].interventions[0]", i -> assertThat(i).isEqualTo("UNDO_TURN"))
                .hasPathSatisfying("$.modelCalls", n -> assertThat(n).as("turn 1 was the harness's").isEqualTo(5))
                .hasPathSatisfying("$.runId", id -> assertThat(id).asString().satisfies(run ->
                        assertThat(http.get().uri("/runs/" + run)).hasStatusOk().bodyText()
                                .contains("MEASURE", "INTERVENE", "MODEL_CALL")));

        assertThat(http.post().uri("/trials?scenario=promised")).hasStatusOk().bodyJson()
                .hasPathSatisfying("$.trials.length()", n -> assertThat(n).isEqualTo(6))
                .hasPathSatisfying("$.counts[2].handedOver", n -> assertThat(n).isEqualTo(2));
    }

    private MvcTestResult run(String body) {
        return http.post().uri("/runs").contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }
}
