package com.agenticsystemdesign.agentsandharnesses.context;

import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.JDBC;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.SCOPE;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.TOOLS;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.newRunId;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.FakeTrace;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelCallException;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.TraceEvent;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import com.agenticsystemdesign.agentsandharnesses.fixtures.Issues;
import com.agenticsystemdesign.agentsandharnesses.gateway.ModelGateway;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestActivityEnvironment;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Hardening, not the lesson (C3, C13 tell that): the model activity on Temporal's activity test environment, with a
 * fake gateway. A retry is a no-op that returns the recorded turn; a cancelled activity interrupts the call in
 * flight; failures no retry can fix are not retried.
 */
class ModelActivitiesHardeningTest {

    private static final ActivityOptions OPTIONS = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofMinutes(1))
            .setHeartbeatTimeout(Duration.ofSeconds(2))
            .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(3)
                    .setInitialInterval(Duration.ofMillis(10)).build())
            .build();

    private final RunRecord record = new RunRecord(JDBC);
    private final FakeTrace trace = new FakeTrace();
    private final ContextBuilder contexts = new ContextBuilder(record, TOOLS, trace, properties());
    private final RecordActivitiesImpl records = new RecordActivitiesImpl(record, new Issues(), JDBC);
    private final AtomicInteger gatewayCalls = new AtomicInteger();
    private final List<ModelRequest> requests = new CopyOnWriteArrayList<>();
    private final TestActivityEnvironment temporal = TestActivityEnvironment.newInstance();

    @AfterEach
    void close() {
        temporal.close();
    }

    private ModelActivities activities(ModelGateway gateway) {
        temporal.registerActivitiesImplementations(
                new ModelActivitiesImpl(record, contexts, gateway, trace, properties()));
        return temporal.newActivityStub(ModelActivities.class, OPTIONS);
    }

    /** Answers with one read_file call, metered in the trace the way the real gateway does. */
    private ModelTurn answer(ModelRequest request, int seq, int attempt) {
        gatewayCalls.incrementAndGet();
        requests.add(request);
        var usage = new Usage(812, 24, 0, 790, 950);
        trace.record(new TraceEvent(request.runId(), TraceEvent.Kind.MODEL_CALL, "scripted", seq, attempt, "ok",
                usage, 0.0021, "1 tool call"));
        return new ModelTurn(seq, List.of(new ToolCall("call_1_1", "read_file", "{\"path\":\"src/shop/Checkout.java\"}")),
                "Reading Checkout first.", usage, 0.0021, 0.0032, attempt);
    }

    @Test
    void aRetriedActivityReturnsWhatWasRecordedWithoutCallingTheModelAgain() {
        String runId = newRunId();
        ModelActivities model = activities((request, seq, attempt, max) -> answer(request, seq, attempt));
        var turn = new ModelTurnRequest(runId, 1, 1, 0.50, List.of("You have 19 turns left."), SCOPE, false);

        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        ModelTurn first = model.nextTurn(turn);
        ModelTurn retried = model.nextTurn(turn);

        assertThat(gatewayCalls).as("one model call for the seq").hasValue(1);
        assertThat(first.seq()).as("notes at seq, reply at seq + 1").isEqualTo(2);
        assertThat(retried.seq()).isEqualTo(2);
        assertThat(retried.toolCalls()).isEqualTo(first.toolCalls());
        assertThat(retried.text()).isEqualTo(first.text());
        assertThat(retried.usage()).as("usage and cost come back from the trace").isEqualTo(first.usage());
        assertThat(retried.costUsd()).isEqualTo(0.0021);
        assertThat(record.all(runId)).extracting(RunRecord.Entry::role)
                .containsExactly(RunRecord.Role.USER, RunRecord.Role.HARNESS, RunRecord.Role.ASSISTANT);

        ModelRequest sent = requests.getFirst();
        assertThat(sent.stablePrefixMessages()).isEqualTo(2);
        assertThat(sent.maxOutputTokens()).isEqualTo(1024);
        assertThat(sent.messages().getLast()).isEqualTo(ChatMessage.user("Harness: You have 19 turns left."));

        // The tool activity's and the outcome's retries are no-ops too.
        var results = new RecordedToolResults(record, new ArtifactStore(JDBC), properties());
        assertThat(results.record(runId, 3, "call_1_1", "read_file", "class Checkout {}"))
                .isEqualTo(results.record(runId, 3, "call_1_1", "read_file", "class Checkout { }"));
        var spec = new TaskSpec(runId, "ISSUE-101", new Requester("ana", Role.MAINTAINER), Audience.PRIVATE, SCOPE,
                new Limits(20, 180, 240, 0.50, 3, 5, 3, 1024), "r1", false);
        var outcome = new RunOutcome(RunOutcome.Status.CANCELLED, "hard deadline",
                new Findings(List.of("read_file src/shop/Checkout.java: ok"), "Reading Checkout first.", null),
                0.0021, 1);
        records.saveOutcome(runId, spec, outcome);
        records.saveOutcome(runId, spec, outcome);
        assertThat(JDBC.sql("select count(*) from run_outcomes where run_id = ?").param(runId)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void cancellingTheActivityInterruptsTheModelCallInFlight() throws Exception {
        String runId = newRunId();
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        ModelActivities model = activities((request, seq, attempt, max) -> {
            started.countDown();
            try {
                Thread.sleep(Duration.ofMinutes(5)); // a provider call that would hang past the hard deadline
                throw new AssertionError("the call was never interrupted");
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw new ModelCallException(ModelCallException.Kind.SERVER_ERROR, "cancelled", 0, e);
            }
        });
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));

        var call = CompletableFuture.supplyAsync(
                () -> model.nextTurn(new ModelTurnRequest(runId, 1, 1, 0.50, List.of(), SCOPE, false)));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        temporal.requestCancelActivity();

        assertThat(interrupted.await(10, TimeUnit.SECONDS)).as("the provider call's thread was interrupted").isTrue();
        assertThatThrownBy(() -> call.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(CanceledFailure.class);
        assertThat(record.at(runId, 1)).as("nothing recorded for a cancelled turn").isEmpty();
    }

    @Test
    void anExhaustedBudgetOrABadRequestIsNotRetried() {
        String budgetRun = newRunId();
        String badRun = newRunId();
        ModelActivities model = activities((request, seq, attempt, max) -> {
            gatewayCalls.incrementAndGet();
            if (request.runId().equals(budgetRun)) {
                throw new ModelGateway.BudgetExhaustedException("0.0004 left, one attempt costs 0.0011");
            }
            throw new ModelCallException(ModelCallException.Kind.BAD_REQUEST, "tool schema rejected");
        });
        records.recordTask(new TaskRecord(budgetRun, "ISSUE-101", null, false));
        records.recordTask(new TaskRecord(badRun, "ISSUE-101", null, false));

        assertThatThrownBy(() -> model.nextTurn(new ModelTurnRequest(budgetRun, 1, 1, 0.0004, List.of(), SCOPE, false)))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(ModelGateway.BUDGET_EXHAUSTED);
                    assertThat(failure.isNonRetryable()).isTrue();
                });
        assertThatThrownBy(() -> model.nextTurn(new ModelTurnRequest(badRun, 1, 1, 0.50, List.of(), SCOPE, false)))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(ModelActivitiesImpl.BAD_REQUEST);
                    assertThat(failure.isNonRetryable()).isTrue();
                });
        assertThat(gatewayCalls).as("one attempt each, though three are allowed").hasValue(2);
    }
}
