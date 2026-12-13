package com.agenticsystemdesign.evals.run;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** The endpoints the demo drives: their request bodies bind and their answers serialize. */
@EvalsTest
class EvalEndpointsHardeningTest {

    @Autowired
    WebApplicationContext web;

    @Autowired
    Runs runs;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Test
    void aRunStartedOverHttpCanBeFollowedAndCompared() throws Exception {
        shop.seed();
        evalSet.seed();
        ScriptedSupport.agent(registry);
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(web).build();

        mvc.perform(get("/evals/cases")).andExpect(status().isOk())
                .andExpect(jsonPath("$.setVersion").value(startsWith("set@")))
                .andExpect(jsonPath("$.heldOut[0].caseId").exists())
                .andExpect(jsonPath("$.heldOut[0].fixtureHash").doesNotExist())
                .andExpect(jsonPath("$.coverage.heldOut").isNumber());

        String body = mvc.perform(post("/evals/runs").contentType(MediaType.APPLICATION_JSON).content("""
                        {"name": "http", "versions": ["v1-baseline", "v2-payment-result"], "trials": 1,
                         "splits": ["TUNING"], "caseIds": ["declined-refund", "final-sale"]}"""))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RUNNING"))
                .andExpect(jsonPath("$.judge").doesNotExist())
                .andExpect(jsonPath("$.progress.trialsPlanned").value(4))
                .andReturn().getResponse().getContentAsString();
        String runId = JsonMapper.builder().build().readTree(body).path("runId").asString();
        RunAwait.finished(runs, runId);

        mvc.perform(get("/evals/runs/{id}", runId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETE"))
                .andExpect(jsonPath("$.progress.trialsRecorded").value(4));
        mvc.perform(get("/evals/runs/{id}/trials", runId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.trials", hasSize(4)));
        mvc.perform(get("/evals/runs/{id}/compare", runId).param("baseline", "v1-baseline")
                        .param("candidate", "v2-payment-result"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decision").value("INCONCLUSIVE"))
                .andExpect(jsonPath("$.markdown").value(startsWith("build/evals/" + runId)));

        mvc.perform(post("/evals/runs").contentType(MediaType.APPLICATION_JSON).content("""
                        {"versions": ["v9-missing"]}""")).andExpect(status().isBadRequest());
        mvc.perform(get("/evals/runs/{id}", "run-missing")).andExpect(status().isNotFound());
        mvc.perform(post("/evals/drafts/{id}/review", "draft-warranty-question")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                        {"reviewer": "", "decision": "ADMIT"}""")).andExpect(status().isBadRequest());
    }
}
