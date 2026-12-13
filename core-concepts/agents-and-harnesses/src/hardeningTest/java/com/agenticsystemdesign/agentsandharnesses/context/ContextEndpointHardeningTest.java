package com.agenticsystemdesign.agentsandharnesses.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import com.agenticsystemdesign.agentsandharnesses.web.Identity;
import java.util.EnumSet;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Hardening, not the lesson: {@code GET /runs/{id}/context} in the app, on a run the engine actually ran. */
class ContextEndpointHardeningTest extends HarnessTestSupport {

    @Autowired ContextController controller;
    @Autowired RunRecord record;

    @Test
    void theContextEndpointShowsWhatTheModelWouldSeeAndWritesNothing() throws Exception {
        String taskId = newTaskId();
        model.use(ScriptedModel.script().finishes("nothing to change"));
        newRun(taskId).run(new TaskSpec(taskId, "ISSUE-101", Specs.ANA, Audience.PRIVATE,
                new ToolScope(EnumSet.allOf(ToolName.class), null), Specs.limits(), "r1", List.of("ana"), false,
                "suite-bot"));
        MockMvc http = MockMvcBuilders.standaloneSetup(controller).build();

        http.perform(get("/runs/{id}/context", taskId).header(Identity.HEADER, "ana"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextSeq").value(2))
                .andExpect(jsonPath("$.tools").value(9))
                .andExpect(jsonPath("$.prefixMessages").value(2))
                .andExpect(jsonPath("$.prefixFingerprint", Matchers.matchesPattern("[0-9a-f]{64}")))
                .andExpect(jsonPath("$.progressNote").doesNotExist())
                .andExpect(jsonPath("$.estimatedTokens", Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.window").value(8192));
        http.perform(get("/runs/{id}/context", "no-such-run").header(Identity.HEADER, "ana"))
                .andExpect(status().isNotFound());
        // Only the run's requester or a maintainer may read it.
        http.perform(get("/runs/{id}/context", taskId)).andExpect(status().isForbidden());
        http.perform(get("/runs/{id}/context", taskId).header(Identity.HEADER, "tom"))
                .andExpect(status().isForbidden());

        assertThat(record.all(taskId)).hasSize(2);
    }
}
