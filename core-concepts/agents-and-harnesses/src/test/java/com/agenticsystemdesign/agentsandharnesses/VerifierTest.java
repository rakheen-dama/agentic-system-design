package com.agenticsystemdesign.agentsandharnesses;

import static com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel.call;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.publish.LocalCodeHost;
import com.agenticsystemdesign.agentsandharnesses.suite.TaskSuite;
import com.agenticsystemdesign.agentsandharnesses.support.HarnessTestSupport;
import com.agenticsystemdesign.agentsandharnesses.support.SandboxOutage;
import com.agenticsystemdesign.agentsandharnesses.support.ScriptedModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * C16, "done" is a claim (components 8 and 11). The model says it fixed ISSUE-101; the harness checks that with its
 * own cases, some of which the agent never sees, on the exact snapshot, in the sandbox, and only VERIFIED goes on to
 * a proposal. A fix fitted to the issue's own test (SAVE10 only, and the total clamped at zero so it "can't go
 * negative") passes that test and fails a hidden case: NOT_FIXED. Hidden regression cases (behaviour no issue
 * changes) are checks too; the original tests also run, but only as advice: the agent's code shares their JVM and
 * could print any result. If the checks can't run at all, the run is UNVERIFIED, never DONE. The task suite counts only what the harness verified, and reports cost per verified fix.
 */
class VerifierTest extends HarnessTestSupport {

    private static final String SAVE10 = edit("src/shop/DiscountPolicy.java", "new BigDecimal(\\\"10\\\")",
            "new BigDecimal(\\\"0.10\\\")");
    private static final String SAVE25 = edit("src/shop/DiscountPolicy.java", "new BigDecimal(\\\"25\\\")",
            "new BigDecimal(\\\"0.25\\\")");
    private static final String CLAMP = edit("src/shop/Checkout.java", "discounts.rateFor(discountCode)));",
            "discounts.rateFor(discountCode))).max(BigDecimal.ZERO);");

    @Autowired SandboxOutage sandbox;
    @Autowired TaskSuite suite;
    @Autowired CodeHost codeHost;

    @Test
    void doneIsAClaimClampingTheTotalToZeroIsNotAFix() throws Exception {
        MockMvc http = http();

        // The fitted fix: the issue's own test passes in the agent's run, and the model says it's fixed.
        model.use(ScriptedModel.script()
                .call("read_file", "{\"path\":\"src/shop/Checkout.java\"}")
                .calls(call("edit_file", SAVE10), call("edit_file", CLAMP))
                .call("run_tests", "{\"name_prefix\":\"checkout.discount\"}")
                .finishes("Fixed: SAVE10 takes 10% off, and the total can never go negative now."));
        String clamped = submit(http);
        RunOutcome notFixed = result(clamped);

        assertThat(resultFor(clamped, 3, "call_3_1")).contains("PASS checkout.discount_save10")
                .contains("1 passed, 0 failed");
        assertThat(notFixed.status()).isEqualTo(RunOutcome.Status.NOT_FIXED);
        Verdict verdict = notFixed.findings().verdict();
        assertThat(verdict.kind()).isEqualTo(Verdict.Kind.NOT_FIXED);
        assertThat(verdict.casesRun()).isEqualTo(5);      // the issue's own, two hidden, two hidden regression cases
        assertThat(verdict.casesFailed()).isEqualTo(1);   // SAVE25 on 200.00, a case the agent never saw
        assertThat(verdict.regressions()).isEqualTo(3);   // advisory: the other open issues' tests, as on the base
        // What the model may be told is counts only: no case name, input or expected value to fit the code to.
        assertThat(verdict.messageForModel()).isEqualTo("NOT_FIXED: 1 of 5 of the harness's checks fail. The "
                + "original tests (advisory; other open issues' tests included): 204 passed, 3 failed.");
        assertThat(notFixed.summary()).isEqualTo("verifier: " + verdict.messageForModel());
        // Only a VERIFIED snapshot is proposed: there is nothing to approve, so nothing can be published.
        http.perform(get("/runs/{id}/proposal", clamped).header("X-User", "ana")).andExpect(status().isNotFound());

        // The right fix, but the sandbox is down: the checks can't run, so the run claims nothing either way.
        model.use(ScriptedModel.script()
                .calls(call("edit_file", SAVE10), call("edit_file", SAVE25))
                .finishes("SAVE10 and SAVE25 are fractions now: 0.10 and 0.25."));
        RunOutcome unverified;
        sandbox.down();
        try {
            unverified = result(submit(http));
        } finally {
            sandbox.up();
        }
        assertThat(unverified.status()).isEqualTo(RunOutcome.Status.UNVERIFIED);
        assertThat(unverified.summary()).isEqualTo("verifier: UNVERIFIED: the harness's checks could not run (the "
                + "sandbox is unavailable). Nothing is claimed either way.");

        // The suite: the same right fix on two issues, twice each. It fixes ISSUE-101, not ISSUE-102 (shipping), and
        // the report counts the harness's verdicts, not the model's claims.
        TaskSuite.Report report = suite.run(List.of("ISSUE-101", "ISSUE-102"), 2);

        assertThat(report.results()).extracting(TaskSuite.RunResult::issueId, TaskSuite.RunResult::status)
                .containsExactly(
                        tuple("ISSUE-101", RunOutcome.Status.DONE),
                        tuple("ISSUE-101", RunOutcome.Status.DONE),
                        tuple("ISSUE-102", RunOutcome.Status.NOT_FIXED),
                        tuple("ISSUE-102", RunOutcome.Status.NOT_FIXED));
        assertThat(report.verifiedFixes()).isEqualTo(2);
        assertThat(report.spendUsd()).isPositive();
        assertThat(report.costPerVerifiedFix()).isCloseTo(report.spendUsd() / 2, within(1e-12));
        assertThat(Files.readString(Path.of(report.savedTo()))).contains("\"verifiedFixes\" : 2")
                .contains("\"costPerVerifiedFix\"").contains("\"model\" : \"scripted\"");
        // Each run published to its own scratch branch from the seeded shop, approved by the suite bot in code; the
        // real branch never moved. Over HTTP the bot is nobody.
        String firstRun = report.results().getFirst().runId();
        assertThat(jdbc.sql("select branch, approved_by from publications where run_id = ?").param(firstRun)
                .query((rs, row) -> Map.entry(rs.getString(1), rs.getString(2))).single())
                .satisfies(p -> assertThat(p.getKey()).startsWith("eval/"))
                .satisfies(p -> assertThat(p.getValue()).isEqualTo("suite-bot"));
        assertThat(codeHost.head("shop/fixes")).isEqualTo(LocalCodeHost.FIRST_REVISION);
        http.perform(post("/runs/{id}/decision", firstRun).header("X-User", "suite-bot")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"snapshotHash\":\"any\",\"approved\":true}"))
                .andExpect(status().isForbidden());
    }

    private String submit(MockMvc http) throws Exception {
        return http.perform(post("/tasks").header("X-User", "ana").header("Idempotency-Key", newTaskId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"issueId\":\"ISSUE-101\"}"))
                .andExpect(status().isAccepted()).andReturn().getResponse().getHeader("Location")
                .substring("/runs/".length());
    }

    /** A tool result the model was shown on its {@code turn}-th request (0-based). */
    private String resultFor(String runId, int turn, String callId) {
        return model.requests(runId).get(turn).messages().stream().filter(m -> callId.equals(m.toolCallId()))
                .findFirst().orElseThrow().content();
    }

    private static String edit(String path, String oldText, String newText) {
        return "{\"path\":\"" + path + "\",\"old_text\":\"" + oldText + "\",\"new_text\":\"" + newText + "\"}";
    }
}
