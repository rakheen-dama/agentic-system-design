package com.agenticsystemdesign.agentsandharnesses.run;

import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.budgetExhausted;
import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.call;
import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.calls;
import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.finishes;
import static com.agenticsystemdesign.agentsandharnesses.run.RunFakes.says;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.ANA;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.SUITE_BOT;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.TOM;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.fix;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.investigation;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.limits;
import static com.agenticsystemdesign.agentsandharnesses.run.RunTestEnvironment.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.data.Offset.offset;
import static org.awaitility.Awaitility.await;

import com.agenticsystemdesign.agentsandharnesses.contracts.AgentRunWorkflow;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import com.agenticsystemdesign.agentsandharnesses.contracts.HarnessResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome.Status;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunView.Phase;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.ParentClosePolicy;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowStub;
import io.temporal.client.WorkflowUpdateException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The run's workflow logic on Temporal's test server, with fake activities: limits, deadlines on active time, the
 * approval wait and its validator, the rebase loop, scope refusals, parallel reads and the subagent.
 */
class AgentRunWorkflowHardeningTest {

    private RunTestEnvironment env = new RunTestEnvironment();

    @AfterEach
    void close() {
        env.close();
    }

    private static Decision approve(String hash) {
        return new Decision(hash, ANA, true, "looks right");
    }

    @Test
    void waitingThreeDaysForApprovalUsesNoneOfTheRunsActiveTime() {
        env.model.script(calls(call("edit_file", "{\"path\":\"src/shop/Checkout.java\"}")), finishes("fixed"));
        env.changes.publishes(new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r2"));
        AgentRunWorkflow run = env.start(fix("wait"));

        RunView waiting = env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL);
        assertThat(waiting.pendingProposal().snapshotHash()).isEqualTo("h-r1-1");
        // Waiting for a person holds none of the requester's slots.
        assertThat(env.fakeAdmission.held).doesNotContainKey("wait");
        long before = env.temporal.currentTimeMillis();
        env.temporal.sleep(Duration.ofDays(3));

        // Three days later: still waiting, the clock of active time hasn't moved, no worker was held.
        RunView later = run.view();
        assertThat(later.phase()).isEqualTo(Phase.AWAITING_APPROVAL);
        assertThat(later.activeSeconds()).isEqualTo(waiting.activeSeconds());
        assertThat(env.temporal.currentTimeMillis() - before).isGreaterThanOrEqualTo(Duration.ofDays(3).toMillis());

        // Approved, but the base moved meanwhile: rebase and re-verify run now, on the time that is left.
        run.decide(approve("h-r1-1"));
        RunView again = env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL
                && v.pendingProposal().snapshotHash().equals("h-r2-1"));
        run.decide(approve("h-r2-1"));

        RunOutcome outcome = result(run);
        assertThat(outcome.status()).isEqualTo(Status.DONE);
        assertThat(again.activeSeconds()).isLessThan(limits().hardDeadlineSeconds());
        assertThat(env.changes.rebasedOnto).containsExactly("r2");
        assertThat(env.verifier.verified).containsExactly("h-r1-1", "h-r2-1");
        assertThat(env.changes.publishKeys).containsExactly("wait:h-r1-1", "wait:h-r2-1");
        assertThat(env.records.outcomes.get("wait").status()).isEqualTo(Status.DONE);
        // A slot to work, again to rebase, none held at the end; each one frees itself at the run's deadline.
        assertThat(env.fakeAdmission.acquired).containsExactly("wait", "wait");
        assertThat(env.fakeAdmission.held).isEmpty();
        assertThat(env.fakeAdmission.expiresAt.get("wait")).isEqualTo(env.history("wait").getFirst().getEventTime()
                .getSeconds() * 1000 + env.history("wait").getFirst().getEventTime().getNanos() / 1_000_000
                + RunLimits.executionTimeout(limits()).toMillis());
        env.assertReplays("wait");
    }

    @Test
    void anApprovalForAnotherHashOrFromANonMaintainerIsRefusedWithoutATrace() {
        env.model.script(calls(call("edit_file", "{}")), finishes("fixed"));
        AgentRunWorkflow run = env.start(fix("approve"));
        env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL);

        assertThatThrownBy(() -> run.decide(new Decision("h-r1-1", TOM, true, "lgtm")))
                .isInstanceOf(WorkflowUpdateException.class).hasStackTraceContaining("tom may not decide");
        // The role in the Update is whatever its sender wrote: only a name on the list frozen at intake counts.
        var forged = new Requester("tom", Role.MAINTAINER);
        assertThatThrownBy(() -> run.decide(new Decision("h-r1-1", forged, true, "trust me")))
                .isInstanceOf(WorkflowUpdateException.class).hasStackTraceContaining("tom may not decide");
        var hiredSinceIntake = new Requester("bea", Role.MAINTAINER);
        assertThatThrownBy(() -> run.decide(new Decision("h-r1-1", hiredSinceIntake, true, "new here")))
                .isInstanceOf(WorkflowUpdateException.class).hasStackTraceContaining("bea may not decide");
        assertThatThrownBy(() -> run.decide(approve("h-somebody-else")))
                .isInstanceOf(WorkflowUpdateException.class).hasStackTraceContaining("pending proposal is h-r1-1");
        assertThatThrownBy(() -> run.decide(new Decision("h-r1-1", SUITE_BOT, true, "suite")))
                .isInstanceOf(WorkflowUpdateException.class); // the bot only approves eval runs
        // A refused Update is never written to the history.
        assertThat(env.events("approve", EventType.EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_ACCEPTED)).isEmpty();
        assertThat(run.view().phase()).isEqualTo(Phase.AWAITING_APPROVAL);

        // ana asked for this run and approves it: a maintainer may (the harness verified the change first).
        assertThat(run.decide(approve("h-r1-1"))).isEqualTo("publishing");
        assertThat(result(run).status()).isEqualTo(Status.DONE);
        assertThat(env.events("approve", EventType.EVENT_TYPE_WORKFLOW_EXECUTION_UPDATE_ACCEPTED)).hasSize(1);

        // On an eval run, the suite bot's approval is the one that counts.
        TaskSpec eval = fix("eval");
        eval = new TaskSpec(eval.taskId(), eval.issueId(), eval.requester(), eval.audience(), eval.scope(),
                eval.limits(), eval.baseRevision(), eval.maintainers(), true, eval.suiteBot());
        AgentRunWorkflow evalRun = env.start(eval);
        env.awaitView(evalRun, v -> v.phase() == Phase.AWAITING_APPROVAL);
        evalRun.decide(new Decision("h-r1-1", SUITE_BOT, true, "suite"));
        assertThat(result(evalRun).status()).isEqualTo(Status.DONE);
    }

    @Test
    void aCancelThatArrivesWhileAnApprovalIsRecordedStillPublishesItOnce() throws Exception {
        env.model.script(calls(call("edit_file", "{}")), finishes("fixed"));
        CountDownLatch release = env.changes.holdDecisions();
        AgentRunWorkflow run = env.start(fix("cancel-on-approve"));
        env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL);
        try {
            assertThat(run.decide(approve("h-r1-1"))).isEqualTo("publishing");
            assertThat(env.changes.decisionEntered.await(30, TimeUnit.SECONDS)).isTrue();

            // ana was told "publishing"; a cancel now, while the decision is written, must not take that back.
            WorkflowStub.fromTyped(run).cancel();
            await().atMost(Duration.ofSeconds(30)).until(() -> taskCompletedAfterTheCancel("cancel-on-approve"));
        } finally {
            release.countDown();
        }

        // Temporal closes a workflow whose cancel was requested as cancelled; the run's own outcome says what it did.
        assertThatThrownBy(() -> result(run)).isInstanceOf(WorkflowFailedException.class);
        assertThat(env.changes.decisions).hasSize(1);
        assertThat(env.changes.publishKeys).containsExactly("cancel-on-approve:h-r1-1");
        assertThat(env.records.outcomes.get("cancel-on-approve").status()).isEqualTo(Status.DONE);
        env.assertReplays("cancel-on-approve");
    }

    /** The workflow has handled the cancel request: a workflow task completed after it. */
    private boolean taskCompletedAfterTheCancel(String workflowId) {
        List<EventType> types = env.history(workflowId).stream().map(e -> e.getEventType()).toList();
        int cancel = types.indexOf(EventType.EVENT_TYPE_WORKFLOW_EXECUTION_CANCEL_REQUESTED);
        return cancel >= 0 && types.subList(cancel, types.size())
                .contains(EventType.EVENT_TYPE_WORKFLOW_TASK_COMPLETED);
    }

    @Test
    void anOutcomeThatCannotBeSavedNeverHoldsTheSlot() {
        env.model.script(finishes("nothing to change"));
        env.records.savesFail = true;
        env.start(investigation("save-fails", limits(), ToolName.FINISH_TASK));

        // The save is retried until the database answers; the slot was given back before it.
        await().atMost(Duration.ofSeconds(30)).until(() -> env.records.saveAttempts.get() >= 2);
        assertThat(env.fakeAdmission.released).contains("save-fails");
        assertThat(env.fakeAdmission.held).doesNotContainKey("save-fails");
    }

    @Test
    void aSlotThatCannotBeReleasedStillLetsTheRunSaveItsOutcome() {
        env.model.script(finishes("nothing to change"));
        env.fakeAdmission.releasesFail = true;
        AgentRunWorkflow run = env.start(investigation("release-fails", limits(), ToolName.FINISH_TASK));

        // A few attempts at the release, then the outcome is saved; the slot row expires at the run's deadline.
        assertThat(result(run).status()).isEqualTo(Status.DONE);
        assertThat(env.records.outcomes).containsKey("release-fails");
        assertThat(env.fakeAdmission.releaseAttempts).hasValue(ActivityPolicies.slotRelease().getRetryOptions()
                .getMaximumAttempts());
        assertThat(env.fakeAdmission.expiresAt).containsKey("release-fails");
    }

    @Test
    void aRebaseThatNoLongerAppliesEndsTheRunWithItsFindingsAndAnExpiredWaitEndsItToo() {
        env.model.script(calls(call("edit_file", "{}")), finishes("fixed"));
        env.changes.publishes(new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r2"));
        env.changes.conflictOnRebase("edit 0 no longer applies to src/shop/Checkout.java");
        AgentRunWorkflow run = env.start(fix("conflict"));
        env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL);
        run.decide(approve("h-r1-1"));

        RunOutcome outcome = result(run);
        assertThat(outcome.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(outcome.findings().notes()).anyMatch(n -> n.startsWith("rebase conflict: edit 0"));
        assertThat(env.changes.publishKeys).containsExactly("conflict:h-r1-1");

        // Nobody decides: the 7-day timer fires (time skipping) and the run ends as APPROVAL_EXPIRED.
        AgentRunWorkflow ignored = env.start(fix("ignored"));
        assertThat(result(ignored).status()).isEqualTo(Status.APPROVAL_EXPIRED);
    }

    @Test
    void anApprovedChangeIsPublishedHoweverLongTheCodeHostIsDown() {
        env.model.script(calls(call("edit_file", "{}")), finishes("fixed"));
        env.changes.failPublishes(12); // more attempts than any other activity gets
        AgentRunWorkflow run = env.start(fix("down"));
        env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL);
        run.decide(approve("h-r1-1"));

        RunOutcome outcome = result(run);

        assertThat(outcome.status()).isEqualTo(Status.DONE);
        assertThat(env.changes.publishKeys).hasSize(13).containsOnly("down:h-r1-1");
    }

    @Test
    void aRunStopsChasingABaseThatKeepsMoving() {
        env.model.script(calls(call("edit_file", "{}")), finishes("fixed"));
        env.changes.publishes(new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r2"),
                new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r3"),
                new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r4"),
                new PublishResult(PublishResult.Kind.BASE_MOVED, null, "r5"));
        AgentRunWorkflow run = env.start(fix("busy"));
        for (String hash : List.of("h-r1-1", "h-r2-1", "h-r3-1", "h-r4-1")) {
            env.awaitView(run, v -> v.phase() == Phase.AWAITING_APPROVAL
                    && v.pendingProposal().snapshotHash().equals(hash));
            run.decide(approve(hash));
        }

        RunOutcome outcome = result(run);

        assertThat(outcome.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(outcome.summary()).contains("after " + RunLimits.MAX_REBASES + " rebases");
        assertThat(env.changes.rebasedOnto).containsExactly("r2", "r3", "r4");
    }

    @Test
    void onlyAVerifiedSnapshotIsProposed() {
        env.model.script(calls(call("edit_file", "{}")), finishes("clamped the total to zero"));
        env.verifier.answers(Verdict.Kind.NOT_FIXED, Verdict.Kind.UNVERIFIED);

        RunOutcome notFixed = result(env.start(fix("not-fixed")));
        RunOutcome unverified = result(env.start(fix("unverified")));

        assertThat(notFixed.status()).isEqualTo(Status.NOT_FIXED);
        assertThat(notFixed.findings().verdict().kind()).isEqualTo(Verdict.Kind.NOT_FIXED);
        assertThat(unverified.status()).isEqualTo(Status.UNVERIFIED);
        assertThat(env.changes.proposals).isEmpty();
        assertThat(env.changes.publishKeys).isEmpty();
    }

    @Test
    void theHardDeadlineCancelsTheModelCallInFlightAndTheFindingsAreKept() {
        // Real seconds: time skipping stands still while an activity runs.
        Limits limits = Specs.limits(20, 1, 3, 0.50);
        env.tools.delay(1500);
        env.model.script(calls(call("read_file", "{\"path\":\"src/shop/Checkout.java\"}")), new RunFakes.Slow());
        AgentRunWorkflow run = env.start(investigation("deadline", limits, ToolName.READ_FILE,
                ToolName.FINISH_TASK));

        RunOutcome outcome = result(run);

        assertThat(outcome.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(outcome.summary()).contains("HARD_DEADLINE");
        // The soft deadline passed during the read: the next turn was asked to wrap up.
        List<ModelTurnRequest> requests = env.model.requests("deadline");
        assertThat(requests.get(1).harnessNotes()).anyMatch(n -> n.startsWith("Time is nearly up"));
        // The in-flight model call was cancelled and the run waited until it had stopped.
        assertThat(env.events("deadline", EventType.EVENT_TYPE_ACTIVITY_TASK_CANCEL_REQUESTED)).hasSize(1);
        assertThat(env.events("deadline", EventType.EVENT_TYPE_ACTIVITY_TASK_CANCELED)).hasSize(1);
        assertThat(env.model.inFlight()).isZero();
        // A call cut off mid-flight may have spent anything it was allowed: the budget counts all of it. The spend
        // reported is what was metered (here, the first reply; the real activity also logs the cut-off try).
        assertThat(outcome.reservedUsd()).isCloseTo(0.50, offset(1e-9));
        assertThat(outcome.spendUsd()).isCloseTo(0.001, offset(1e-9));
        assertThat(outcome.turns()).isEqualTo(2);
        // Findings saved, slot released.
        RunOutcome saved = env.records.outcomes.get("deadline");
        assertThat(saved.findings().notes()).contains("read_file {\"path\":\"src/shop/Checkout.java\"}: ok",
                "stopped: HARD_DEADLINE");
        assertThat(env.fakeAdmission.released).containsExactly("deadline");
        env.assertReplays("deadline");
    }

    @Test
    void theRunStopsWhenItsBudgetIsSpentAndACallThatNeverReturnedIsChargedAllItCouldSpend() {
        Limits budget = Specs.limits(20, 180, 240, 0.10);
        env.model.script(calls(0.06, call("read_file", "{\"path\":\"a\"}")),
                calls(0.05, call("read_file", "{\"path\":\"b\"}")));
        RunOutcome spent = result(env.start(investigation("spent", budget, ToolName.READ_FILE)));

        assertThat(spent.status()).isEqualTo(Status.BUDGET);
        assertThat(spent.spendUsd()).isCloseTo(0.11, offset(1e-9));
        assertThat(spent.reservedUsd()).isCloseTo(0.11, offset(1e-9));
        assertThat(spent.turns()).isEqualTo(2);
        // Each call may spend what is left, no more.
        List<ModelTurnRequest> asked = env.model.requests("spent");
        assertThat(asked.get(0).maxCostUsd()).isCloseTo(0.10, offset(1e-9));
        assertThat(asked.get(1).maxCostUsd()).isCloseTo(0.04, offset(1e-9));

        env.model.script(calls(0.03, call("read_file", "{\"path\":\"a\"}")), budgetExhausted());
        RunOutcome exhausted = result(env.start(investigation("exhausted", budget, ToolName.READ_FILE)));
        assertThat(exhausted.status()).isEqualTo(Status.BUDGET);
        // Refused before anything was sent: it reported a charge of nothing, and is charged nothing.
        assertThat(exhausted.reservedUsd()).isCloseTo(0.03, offset(1e-9));
        assertThat(env.model.requests("exhausted")).hasSize(2);

        // An attempt that failed without saying what it was charged is charged all it was allowed.
        env.model.script(new RunFakes.Fail("Overloaded"));
        RunOutcome failed = result(env.start(investigation("failed", budget, ToolName.READ_FILE)));
        assertThat(failed.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(failed.summary()).isEqualTo("stopped: MODEL_FAILED");
        assertThat(failed.reservedUsd()).isCloseTo(0.10, offset(1e-9));
        assertThat(failed.spendUsd()).isZero();
    }

    @Test
    void theWorkflowRetriesAFailedModelCallWithWhatIsLeftAndADeadWorkersCallIsChargedWhatItDeclared() {
        Limits budget = Specs.limits(20, 180, 240, 0.10);
        var finish = call("finish_task", "{\"summary\":\"done\"}");
        env.model.script(new RunFakes.Fail(FailureTypes.MODEL_CALL_FAILED, true, 0.02), calls(0.01, finish));
        RunOutcome retried = result(env.start(investigation("retried", budget, ToolName.FINISH_TASK)));

        assertThat(retried.status()).isEqualTo(Status.DONE);
        // The same turn, the same seq, the next attempt, with what is left after the first was charged.
        List<ModelTurnRequest> asked = env.model.requests("retried");
        assertThat(asked).extracting(ModelTurnRequest::seq).containsExactly(1, 1);
        assertThat(asked).extracting(ModelTurnRequest::attempt).containsExactly(1, 2);
        assertThat(asked.get(1).maxCostUsd()).isCloseTo(0.08, offset(1e-9));
        assertThat(retried.reservedUsd()).isCloseTo(0.03, offset(1e-9));
        assertThat(retried.spendUsd()).isCloseTo(0.03, offset(1e-9));
        assertThat(retried.turns()).isEqualTo(1);
        // Temporal never retries a model activity: each attempt is its own, after a durable pause.
        assertThat(env.scheduledActivities("retried")).filteredOn(t -> t.startsWith("Model")).hasSize(2);
        assertThat(env.events("retried", EventType.EVENT_TYPE_TIMER_STARTED)).isNotEmpty();
        env.assertReplays("retried");

        // Its worker died mid-call: the attempt is charged the reservation it heartbeated before calling, not all
        // it was allowed, so the run carries on (real seconds: the heartbeat timeout is 10 s).
        env.model.script(new RunFakes.Dies(0.004), calls(0.001, finish));
        RunOutcome survived = result(env.start(investigation("died", budget, ToolName.FINISH_TASK)));

        assertThat(survived.status()).isEqualTo(Status.DONE);
        assertThat(env.model.requests("died").get(1).maxCostUsd()).isCloseTo(0.096, offset(1e-9));
        assertThat(survived.reservedUsd()).isCloseTo(0.005, offset(1e-9));
        assertThat(survived.spendUsd()).isCloseTo(0.001, offset(1e-9));

        // Three attempts that fail: the turn fails for good.
        var down = new RunFakes.Fail(FailureTypes.MODEL_CALL_FAILED, true, 0.001);
        env.model.script(down, down, down, calls(0.001, finish));
        RunOutcome failed = result(env.start(investigation("down", budget, ToolName.FINISH_TASK)));
        assertThat(failed.summary()).isEqualTo("stopped: MODEL_FAILED");
        assertThat(env.model.requests("down")).hasSize(ActivityPolicies.MODEL_ATTEMPTS);
        assertThat(failed.reservedUsd()).isCloseTo(0.003, offset(1e-9));
    }

    /**
     * Seen live (WP8c): qwen3.5:4b garbled a tool call, Ollama failed the request (500, no reply), and three in a row
     * ended a run as MODEL_FAILED. It is a failed call the model can fix: the attempt is charged as before, the turn
     * is over, the model is told and takes the next one; the repair limit ends a model that keeps garbling.
     */
    @Test
    void aToolCallTheModelGarbledIsAFailedCallItIsToldAboutAndTheRepairLimitEndsARunThatKeepsGarbling() {
        var garbled = new RunFakes.Fail(FailureTypes.MODEL_TOOL_CALL_MALFORMED, false, 0.002);
        env.model.script(calls(call("read_prod_logs", "{}")), garbled, finishes("done"));
        RunOutcome repaired = result(env.start(investigation("garbled", limits(), ToolName.READ_FILE,
                ToolName.FINISH_TASK)));

        assertThat(repaired.status()).isEqualTo(Status.DONE);
        assertThat(repaired.turns()).isEqualTo(3);
        assertThat(repaired.reservedUsd()).isCloseTo(0.001 + 0.002 + 0.001, offset(1e-9));
        assertThat(repaired.spendUsd()).isCloseTo(0.004, offset(1e-9));
        List<ModelTurnRequest> asked = env.model.requests("garbled");
        // Seqs: reply 1; the refusal's result 2, the garbled reply would have been 3; so the note is 3, the reply 4.
        assertThat(asked).extracting(ModelTurnRequest::seq).containsExactly(1, 2, 3);
        assertThat(asked).extracting(ModelTurnRequest::attempt).containsExactly(1, 1, 1);
        assertThat(asked.get(2).toolResults()).isEmpty();
        assertThat(asked.get(2).harnessNotes()).singleElement().asString()
                .startsWith("Your last reply had a tool call that could not be parsed");
        assertThat(asked.get(2).maxCostUsd()).isCloseTo(0.50 - 0.003, offset(1e-9));
        assertThat(repaired.findings().notes()).anyMatch(n -> n.startsWith("model reply had a tool call that could "
                + "not be parsed") && n.endsWith("charged $0.002000"));
        env.assertReplays("garbled");

        env.model.script(garbled, garbled, garbled, finishes("never asked"));
        RunOutcome gaveUp = result(env.start(investigation("garbling", limits(), ToolName.READ_FILE,
                ToolName.FINISH_TASK)));
        assertThat(gaveUp.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(gaveUp.summary()).isEqualTo("stopped: REPAIR_LIMIT");
        assertThat(env.model.requests("garbling")).extracting(ModelTurnRequest::seq).containsExactly(1, 1, 2);
        assertThat(gaveUp.reservedUsd()).isCloseTo(0.006, offset(1e-9));
        env.assertReplays("garbling");
    }

    @Test
    void theSameCallWithTheSameResultIsNudgedThenStoppedButTestsAfterAnEditAreProgress() {
        var runTests = call("run_tests", "{}");
        env.model.script(calls(runTests), calls(runTests), calls(runTests), calls(runTests), calls(runTests));
        RunOutcome looping = result(env.start(investigation("loop", limits(), ToolName.RUN_TESTS)));

        assertThat(looping.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(looping.summary()).contains("REPEATS");
        List<ModelTurnRequest> requests = env.model.requests("loop");
        assertThat(requests).hasSize(5);
        assertThat(requests.get(3).harnessNotes()).anyMatch(n -> n.contains("same result 3 times"));

        var edit = call("edit_file", "{\"path\":\"src/shop/Checkout.java\"}");
        env.model.script(calls(runTests), calls(edit), calls(runTests), calls(edit), calls(runTests), calls(edit),
                calls(runTests), calls(edit), calls(runTests), calls(edit), calls(runTests), finishes("done"));
        RunOutcome progressing = result(env.start(investigation("progress", limits(), ToolName.RUN_TESTS,
                ToolName.EDIT_FILE, ToolName.FINISH_TASK)));

        assertThat(progressing.status()).isEqualTo(Status.DONE);
        assertThat(env.model.requests("progress")).allMatch(r -> r.harnessNotes().isEmpty());
        // Every applied edit moved the workspace on by one.
        assertThat(env.tools.requests).filteredOn(r -> r.runId().equals("progress"))
                .filteredOn(r -> r.call().name().equals("run_tests"))
                .extracting(r -> r.workspace().editCount()).containsExactly(0, 1, 2, 3, 4, 5);
    }

    @Test
    void anEditThatFailsForGoodEndsTheRunWithItsFindingsInsteadOfGuessingTheWorkspace() {
        env.tools.failEditsForGood();
        env.model.script(calls(call("read_file", "{\"path\":\"a\"}")),
                calls(call("edit_file", "{\"path\":\"a\"}"), call("read_file", "{\"path\":\"a\"}")),
                finishes("never reached"));

        RunOutcome outcome = result(env.start(fix("lost-edit")));

        assertThat(outcome.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(outcome.summary()).isEqualTo("stopped: EDIT_LOST");
        assertThat(outcome.findings().notes()).contains("read_file {\"path\":\"a\"}: ok")
                .anyMatch(n -> n.startsWith("call_2_1 edit_file failed for good (the edit log could not be read back)"));
        // Nothing after the lost edit: not the read in the same turn, not another model turn, no snapshot.
        assertThat(env.model.requests("lost-edit")).hasSize(2);
        assertThat(env.tools.requests).extracting(r -> r.call().name()).containsExactly("read_file", "edit_file");
        assertThat(env.verifier.verified).isEmpty();
        assertThat(env.records.outcomes.get("lost-edit").status()).isEqualTo(Status.INCOMPLETE);
        assertThat(env.fakeAdmission.released).containsExactly("lost-edit");
        env.assertReplays("lost-edit");

        // An edit cut off by the hard deadline is not a lost edit: the run stopped, it didn't lose track.
        env.tools.delay(3000);
        env.model.script(calls(call("edit_file", "{\"path\":\"a\"}")), finishes("never reached"));
        RunOutcome cut = result(env.start(investigation("cut-edit", Specs.limits(20, 1, 1, 0.50), ToolName.EDIT_FILE,
                ToolName.FINISH_TASK)));
        assertThat(cut.summary()).isEqualTo("stopped: HARD_DEADLINE");
        assertThat(cut.findings().notes()).noneMatch(n -> n.contains("EDIT_LOST") || n.contains("failed for good"));
        // A soft deadline at the hard one can't matter, so it arms no timer. Two timers due at the same instant
        // once wedged this run: the first one's workflow task cancelled the second as it fired, and Temporal's
        // in-memory server (1.42.0) refuses that CancelTimer and loses the fired event (the real server retries
        // the workflow task).
        assertThat(env.events("cut-edit", EventType.EVENT_TYPE_TIMER_STARTED)).hasSize(1);
    }

    @Test
    void aCallOutsideTheScopeIsRefusedBeforeAnythingIsScheduled() {
        env.model.script(
                calls(call("read_prod_logs", "{}"), call("read_file", "{\"path\":\"a\"}")),
                calls(call("edit_file", "{}")),
                calls(call("publish_fix", "{\"branch\":\"main\"}")),
                calls(call("read_prod_logs", "{}")));
        RunOutcome outcome = result(env.start(investigation("scope", limits(), ToolName.READ_FILE,
                ToolName.FINISH_TASK)));

        // Three refusals in a row hit the repair limit.
        assertThat(outcome.status()).isEqualTo(Status.INCOMPLETE);
        assertThat(outcome.summary()).contains("REPAIR_LIMIT");
        // Only the call in scope was ever scheduled; each refusal is a tool result the next model turn records.
        assertThat(env.scheduledActivities("scope")).filteredOn(t -> t.startsWith("Model") || t.startsWith("Tool"))
                .containsExactly("ModelNextTurn", "ToolRun", "ModelNextTurn", "ModelNextTurn", "ModelNextTurn");
        assertThat(env.tools.requests).extracting(r -> r.call().name()).containsExactly("read_file");
        List<ModelTurnRequest> requests = env.model.requests("scope");
        assertThat(requests.get(1).toolResults()).containsExactly(new HarnessResult("call_1_1", "read_prod_logs",
                "Refused: read_prod_logs is not a tool of this run."));
        assertThat(requests.get(1).harnessNotes()).isEmpty();
        // Seqs: reply 1, the read 2; the refusal's result 3, then the reply 4.
        assertThat(requests.get(1).seq()).isEqualTo(3);
        assertThat(requests.get(2).seq()).isEqualTo(5);
        // The model is only ever offered the scope fixed at intake.
        assertThat(requests).allMatch(r -> r.scope().tools().equals(java.util.Set.of(ToolName.READ_FILE,
                ToolName.FINISH_TASK)) && r.scope().destination() == null);
    }

    @Test
    void readOnlyCallsOfOneTurnRunAsParallelActivitiesAndAnEditRunsAlone() {
        env.tools.delay(200);
        env.model.script(
                calls(call("read_file", "{\"path\":\"a\"}"), call("read_file", "{\"path\":\"b\"}"),
                        call("search_code", "{\"query\":\"apply\"}")),
                calls(call("read_file", "{\"path\":\"a\"}"), call("edit_file", "{\"path\":\"a\"}"),
                        call("read_file", "{\"path\":\"a\"}")),
                finishes("done"));
        RunOutcome outcome = result(env.start(investigation("parallel", RunTestEnvironment.with(limits(), 2, 1200),
                ToolName.READ_FILE,
                ToolName.SEARCH_CODE, ToolName.EDIT_FILE, ToolName.FINISH_TASK)));

        assertThat(outcome.status()).isEqualTo(Status.DONE);
        // At most two at once (the cap), and the first two were scheduled by the same workflow task.
        assertThat(env.tools.maxInFlight()).isEqualTo(2);
        Map<Long, Long> perWorkflowTask = env.events("parallel", EventType.EVENT_TYPE_ACTIVITY_TASK_SCHEDULED)
                .stream().filter(e -> e.getActivityTaskScheduledEventAttributes().getActivityType().getName()
                        .equals("ToolRun"))
                .collect(Collectors.groupingBy(e -> e.getActivityTaskScheduledEventAttributes()
                        .getWorkflowTaskCompletedEventId(), java.util.TreeMap::new, Collectors.counting()));
        assertThat(perWorkflowTask.values()).containsExactly(2L, 1L, 1L, 1L, 1L);
        // Seqs: model reply 1, tools 2-4, model 5, tools 6-8, model 9. The read after the edit sees the edit.
        assertThat(env.model.requests("parallel")).extracting(ModelTurnRequest::seq).containsExactly(1, 5, 9);
        assertThat(env.tools.requests).extracting(ToolRequest::seq).containsExactlyInAnyOrder(2, 3, 4, 6, 7, 8);
        assertThat(env.tools.requests).filteredOn(r -> r.seq() >= 6)
                .extracting(r -> r.workspace().editCount()).containsExactly(0, 0, 1);
    }

    @Test
    void aRunCutOffWhileItsSubagentCallsTheModelEndsOnlyOnceThatCallHasStopped() {
        // Real seconds: the hard deadline passes during the subagent's model call.
        env.model.script(calls(call("investigate", "{\"question\":\"who calls apply?\"}")));
        env.model.scriptSubagent(new RunFakes.Slow());
        RunOutcome outcome = result(env.start(investigation("cut-child", Specs.limits(20, 1, 2, 0.50),
                ToolName.INVESTIGATE, ToolName.FINISH_TASK)));

        assertThat(outcome.summary()).isEqualTo("stopped: HARD_DEADLINE");
        // The parent waited for the child's cancellation, which waited for its model call: nothing is still running
        // (or still to be metered) when the parent saves its outcome.
        assertThat(env.model.inFlight()).isZero();
        assertThat(env.history("cut-child~investigate-1").getLast().getEventType())
                .isEqualTo(EventType.EVENT_TYPE_WORKFLOW_EXECUTION_CANCELED);
        // The parent's deadline stopped it, not the child's own backstop timer, which is due later: two timers due
        // at once wedged this run on the in-memory server (6 of 30 under load), as in the cut-edit case.
        assertThat(env.events("cut-child~investigate-1", EventType.EVENT_TYPE_TIMER_FIRED)).isEmpty();
    }

    @Test
    void theSubagentAnswersReadOnlyWithinItsSliceAndItsFindingsAreCapped() {
        env.model.script(calls(0.10, call("investigate", "{\"question\":\"who calls apply?\"}")),
                finishes("found it"));
        env.model.scriptSubagent(
                calls(call("read_file", "{\"path\":\"src/shop/Checkout.java\"}"), call("edit_file", "{}")),
                says("Findings: Checkout calls DiscountPolicy.apply twice, so the discount is taken twice"));
        RunOutcome outcome = result(env.start(investigation("parent", RunTestEnvironment.with(limits(), 4, 60),
                ToolName.READ_FILE,
                ToolName.INVESTIGATE, ToolName.FINISH_TASK)));

        assertThat(outcome.status()).isEqualTo(Status.DONE);
        String child = "parent~investigate-1";
        List<ModelTurnRequest> childTurns = env.model.requests(child);
        // Read-only tools, no destination, a 30% slice of what was left (0.40), its own record.
        assertThat(childTurns).allMatch(r -> r.subagent() && r.scope().tools().equals(java.util.Set.of(
                ToolName.READ_FILE)) && r.scope().destination() == null);
        assertThat(childTurns.getFirst().maxCostUsd()).isCloseTo(0.12, offset(1e-9));
        assertThat(env.records.tasks).anyMatch(t -> t.runId().equals(child) && t.subagent()
                && t.question().equals("who calls apply?"));
        // It read the parent's workspace and could not edit it.
        assertThat(env.tools.requests).filteredOn(r -> r.runId().equals(child))
                .allMatch(r -> r.workspace().editsRunId().equals("parent") && r.call().name().equals("read_file"));
        // Its refused edit was answered with a tool result too, on its own next turn.
        assertThat(childTurns.get(1).toolResults()).extracting(HarnessResult::callId).containsExactly("call_1_2");
        // Its findings reached the parent's next turn as the investigate call's result, capped; the parent was
        // charged what the child spent (two turns at 0.001), not its whole 0.12 slice.
        HarnessResult findings = env.model.requests("parent").get(1).toolResults().getFirst();
        assertThat(findings.callId()).isEqualTo("call_1_1");
        // The child labelled its answer itself (Claude did, live): the result carries one label, not two.
        assertThat(findings.text()).startsWith("Findings: Checkout calls DiscountPolicy.apply twice");
        assertThat(findings.text().length()).isLessThan(60 + 60);
        assertThat(outcome.spendUsd()).isCloseTo(0.10 + 0.002 + 0.001, offset(1e-9));
        var started = env.events("parent", EventType.EVENT_TYPE_START_CHILD_WORKFLOW_EXECUTION_INITIATED);
        assertThat(started).hasSize(1);
        assertThat(started.getFirst().getStartChildWorkflowExecutionInitiatedEventAttributes().getParentClosePolicy())
                .isEqualTo(ParentClosePolicy.PARENT_CLOSE_POLICY_TERMINATE);
    }
}
