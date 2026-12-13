package com.agenticsystemdesign.agentsandharnesses.suite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** Hardening, not the lesson: the suite's cap, and who may start a suite. */
class SuiteBudgetHardeningTest extends HarnessTestSupport {

    @Autowired TaskSuite suite;
    @Autowired AgentProperties properties;

    @Test
    void aSuiteStartsARunOnlyIfItsCapStillFitsInTheSuitesCap() throws Exception {
        model.use(ScriptedModel.script().finishes("nothing to change"));
        double runCap = properties.runBudgetUsd();

        // Room for exactly one run's cap: the first run spends a little of it, so the second can't be covered.
        TaskSuite.Report report = suite.run(List.of("ISSUE-101", "ISSUE-102"), 1, runCap);

        assertThat(report.runs()).isEqualTo(1);
        assertThat(report.skipped()).containsExactly("ISSUE-102 #1");
        assertThat(report.spendUsd()).isPositive().isLessThanOrEqualTo(report.suiteBudgetUsd());
        assertThat(report.results().getFirst().metered().modelCalls()).isEqualTo(1);
        assertThat(Files.readString(Path.of(report.savedTo()).resolveSibling(report.suiteId() + ".txt")))
                .contains("skipped (suite cap): [ISSUE-102 #1]");
    }

    @Test
    void onlyAMaintainerMayRunTheSuite() throws Exception {
        for (String user : List.of("tom", "suite-bot", "")) {
            http().perform(post("/suite").header("X-User", user).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"issues\":[\"ISSUE-101\"],\"repeats\":1}"))
                    .andExpect(status().isForbidden());
        }
        http().perform(post("/suite").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"issues\":[\"ISSUE-101\"],\"repeats\":0}"))
                .andExpect(status().isBadRequest());
    }
}
