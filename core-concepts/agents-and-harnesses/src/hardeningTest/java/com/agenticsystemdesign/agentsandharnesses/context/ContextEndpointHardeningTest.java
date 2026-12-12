package com.agenticsystemdesign.agentsandharnesses.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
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
        newRun(taskId).run(maintainerTask(taskId, "ISSUE-101")); // records the task at seq 0
        MockMvc http = MockMvcBuilders.standaloneSetup(controller).build();

        http.perform(get("/runs/{id}/context", taskId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextSeq").value(1))
                .andExpect(jsonPath("$.toolsKnown").value(true))
                .andExpect(jsonPath("$.tools").value(9))
                .andExpect(jsonPath("$.prefixMessages").value(2))
                .andExpect(jsonPath("$.prefixFingerprint", Matchers.matchesPattern("[0-9a-f]{64}")))
                .andExpect(jsonPath("$.progressNote").doesNotExist())
                .andExpect(jsonPath("$.estimatedTokens", Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.window").value(8192));
        http.perform(get("/runs/{id}/context", "no-such-run")).andExpect(status().isNotFound());

        assertThat(record.all(taskId)).hasSize(1);
    }
}
