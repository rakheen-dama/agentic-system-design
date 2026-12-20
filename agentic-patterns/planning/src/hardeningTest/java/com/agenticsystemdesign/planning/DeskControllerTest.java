package com.agenticsystemdesign.planning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.planning.gateway.ModelAdapter;
import com.agenticsystemdesign.planning.gateway.ScriptedModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** Requests the API refuses, before any model call, and the one limit a caller can set. */
@SpringBootTest(properties = {"agent.model.provider=scripted", "agent.retry.base-delay=1ms"})
@AutoConfigureMockMvc
class DeskControllerTest {

    @Autowired MockMvc http;
    @Autowired JsonMapper json;
    @Autowired ModelAdapter model;

    @BeforeEach
    void forgetEarlierCalls() {
        ((ScriptedModel) model).reset();
    }

    @Test
    void aBadRequestIsRefusedBeforeTheModelIsAsked() throws Exception {
        String twentyOneSteps = "[" + "{},".repeat(20) + "{}]";
        for (String body : new String[] {"{}", "{\"request\": \" \"}", "{\"request\": \"" + "x".repeat(1_001) + "\"}",
                "{\"request\": \"x\", \"budgetUsd\": 0}", "{\"request\": \"x\", \"plan\": [null]}",
                "{\"request\": \"x\", \"plan\": " + twentyOneSteps + "}"}) {
            assertRefused("/jobs", body);
        }
        String longId = "{\"id\": \"s" + "1".repeat(100) + "\", \"tool\": \"test_batch\", \"batch\": \"B-12\"}";
        assertRefused("/jobs", "{\"request\": \"x\", \"plan\": [" + longId + "]}");
        assertRefused("/blind", "{\"plan\": [" + longId + "]}");
        assertRefused("/blind", "{}");
        assertRefused("/blind", "{\"plan\": " + twentyOneSteps + "}");
        assertRefused("/desk/work?ticks=0", "");
        assertRefused("/desk/work?ticks=101", "");
        assertThat(((ScriptedModel) model).received()).isEmpty();
    }

    private void assertRefused(String path, String body) throws Exception {
        http.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aJobCanLowerItsBudgetAndNotRaiseIt() {
        DeskHttp desk = new DeskHttp(http, json);
        assertThat(budgetOf(desk, 0.0002)).isEqualTo(0.0002);
        assertThat(budgetOf(desk, 5.0)).isEqualTo(0.02);
        desk.post("/desk/work");
    }

    private static double budgetOf(DeskHttp desk, double budgetUsd) {
        String run = desk.post("/jobs", "request", "x", "budgetUsd", budgetUsd).path("runId").asString();
        return desk.get("/runs/" + run).path("totals").path("budgetUsd").asDouble();
    }
}
