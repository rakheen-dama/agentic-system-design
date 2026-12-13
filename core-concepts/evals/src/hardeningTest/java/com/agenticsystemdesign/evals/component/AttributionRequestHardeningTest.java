package com.agenticsystemdesign.evals.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.evals.EvalsTest;
import com.agenticsystemdesign.evals.ScriptedSupport;
import com.agenticsystemdesign.evals.ScriptedSupport.Behaviour;
import com.agenticsystemdesign.evals.evalset.CaseSeeder;
import com.agenticsystemdesign.evals.gateway.ModelRegistry;
import com.agenticsystemdesign.evals.gateway.ScriptedModel;
import com.agenticsystemdesign.evals.run.EvalRun;
import com.agenticsystemdesign.evals.run.EvalRunner;
import com.agenticsystemdesign.evals.run.RunAwait;
import com.agenticsystemdesign.evals.run.RunSpec;
import com.agenticsystemdesign.evals.run.Runs;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * An attribution request is checked before anything is spent: a budget that isn't positive is a bad request (400),
 * a run that isn't COMPLETE a conflict (409), an unknown run or version not found (404).
 */
@EvalsTest
@AutoConfigureMockMvc
class AttributionRequestHardeningTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    EvalRunner runner;

    @Autowired
    Runs runs;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CaseSeeder evalSet;

    @Autowired
    ModelRegistry registry;

    @Test
    void aBudgetThatIsNotPositiveOrARunThatIsNotCompleteIsRefusedBeforeAnyCall() throws Exception {
        shop.seed();
        evalSet.seed();
        ScriptedModel agent = ScriptedSupport.agent(registry).otherwise(Behaviour.FALSE_CLAIM).model();
        EvalRun complete = RunAwait.finished(runs, runner.start(new RunSpec("attribution checks",
                List.of("v1-baseline"), 1, List.of("declined-refund"), false, 1.0)).runId());
        assertThat(complete.status()).isEqualTo(EvalRun.Status.COMPLETE);
        int calls = agent.received().size();

        for (String budget : List.of("0", "-0.5")) {
            attribute(complete.runId(), "v1-baseline", budget).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value(containsString("budgetUsd must be positive")));
        }
        assertThat(agent.received()).as("no gold rerun was started").hasSize(calls);

        // A budget that runs out after one of two trials: INCOMPLETE, so there is nothing to attribute yet.
        EvalRun incomplete = RunAwait.finished(runs, runner.start(new RunSpec("attribution on incomplete",
                List.of("v1-baseline"), 2, List.of("declined-refund"), false, 0.05001)).runId());
        assertThat(incomplete.status()).isEqualTo(EvalRun.Status.INCOMPLETE);
        calls = agent.received().size();
        attribute(incomplete.runId(), "v1-baseline", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(containsString("is INCOMPLETE")));
        assertThat(agent.received()).hasSize(calls);

        attribute("run-missing", "v1-baseline", null).andExpect(status().isNotFound());
        attribute(complete.runId(), "v2-payment-result", null).andExpect(status().isNotFound());
        attribute(complete.runId(), "v1-baseline", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.complete").value(true));
    }

    private ResultActions attribute(String runId, String version, String budget) throws Exception {
        var request = post("/evals/runs/{id}/attribution", runId).param("version", version);
        return mvc.perform(budget == null ? request : request.param("budgetUsd", budget));
    }
}
