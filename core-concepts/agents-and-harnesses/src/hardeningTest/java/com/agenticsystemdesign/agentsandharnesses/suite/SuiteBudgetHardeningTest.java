package com.agenticsystemdesign.agentsandharnesses.suite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** Hardening, not the lesson: the suite's cap, who may start a suite, and a run that fails under it. */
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
    void aRunThatFailsIsReportedTheSuiteGoesOnAndOnlyOneSuiteRunsAtATime() throws Exception {
        model.use(ScriptedModel.script().slowUntilCancelled());
        double runCap = properties.runBudgetUsd();
        var suiteRun = CompletableFuture.supplyAsync(() -> suite.run(List.of("ISSUE-101", "ISSUE-102"), 1, 10 * runCap));

        for (int run = 1; run <= 2; run++) {
            int started = run;
            await().atMost(Duration.ofSeconds(60)).until(() -> model.requests().size() >= started);
            if (run == 1) {
                // While one suite runs, another is refused: the suite cap can't be spent twice.
                http().perform(post("/suite").header("X-User", "ana").contentType(MediaType.APPLICATION_JSON)
                                .content("{\"issues\":[\"ISSUE-101\"],\"repeats\":1}"))
                        .andExpect(status().isConflict());
            }
            // An operator terminates the run mid-call: it ends with no outcome.
            client.newUntypedWorkflowStub(model.requests().get(run - 1).runId()).terminate("stopped by an operator");
        }
        TaskSuite.Report report = suiteRun.get(2, TimeUnit.MINUTES);

        assertThat(report.results()).extracting(TaskSuite.RunResult::issueId, TaskSuite.RunResult::status)
                .containsExactly(tuple("ISSUE-101", null), tuple("ISSUE-102", null));
        assertThat(report.results()).allSatisfy(r -> assertThat(r.summary()).startsWith("the run failed"));
        assertThat(report.spendUsd()).isGreaterThanOrEqualTo(2 * runCap); // each failed run at its whole cap
        assertThat(Files.readString(Path.of(report.savedTo()).resolveSibling(report.suiteId() + ".txt")))
                .contains("FAILED");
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
