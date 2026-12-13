package com.agenticsystemdesign.agentsandharnesses.context;

import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.JDBC;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.SCOPE;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.TOOLS;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.newRunId;
import static com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.properties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.agenticsystemdesign.agentsandharnesses.context.ContextFixture.FakeTrace;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChatMessage;
import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.HarnessResult;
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
import com.agenticsystemdesign.agentsandharnesses.support.Specs;
import com.agenticsystemdesign.agentsandharnesses.trace.JdbcTrace;
import com.agenticsystemdesign.agentsandharnesses.trace.Metering;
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
    private final RecordActivitiesImpl records = new RecordActivitiesImpl(record, new Issues(), JDBC,
            new Metering(JDBC));
    private final AtomicInteger gatewayCalls = new AtomicInteger();
    private final List<ModelRequest> requests = new CopyOnWriteArrayList<>();
    private final TestActivityEnvironment temporal = TestActivityEnvironment.newInstance();

    @AfterEach
    void close() {
        temporal.close();
    }

    private ModelActivities activities(ModelGateway gateway) {
        temporal.registerActivitiesImplementations(
                new ModelActivitiesImpl(record, new RecordedToolResults(record, new ArtifactStore(JDBC), properties()),
                        contexts, gateway, trace));
        return temporal.newActivityStub(ModelActivities.class, OPTIONS);
    }

    private static ModelTurnRequest turn(String runId, int turn, int seq, List<HarnessResult> results,
                                         List<String> notes) {
        return new ModelTurnRequest(runId, turn, seq, 1, 0.50, results, notes, SCOPE, Specs.limits(), false);
    }

    /** How a fake gateway answers an attempt. */
    private interface Answer {
        ModelTurn answer(ModelRequest request, int seq, int attempt, Charges charges);
    }

    /** What the fake attempt has been charged so far. */
    private static final class Charges {
        double usd;
    }

    /** A gateway whose attempts reserve what they are allowed and answer with {@code answer}. */
    private static ModelGateway gateway(Answer answer) {
        return (request, maxCostUsd) -> {
            var charges = new Charges();
            return new ModelGateway.Attempt() {
                public double reservedUsd() { return maxCostUsd; }
                public double chargedUsd() { return charges.usd; }
                public ModelTurn call(int seq, int attempt) { return answer.answer(request, seq, attempt, charges); }
            };
        };
    }

    /** Answers with one read_file call, metered in the trace the way the real gateway does. */
    private ModelTurn answer(ModelRequest request, int seq, int attempt, Charges charges) {
        charges.usd += 0.0021;
        gatewayCalls.incrementAndGet();
        requests.add(request);
        var usage = new Usage(812, 24, 0, 0, 790, 950);
        trace.record(new TraceEvent(request.runId(), TraceEvent.Kind.MODEL_CALL, "scripted", seq, attempt, "ok",
                usage, 0.0021, "1 tool call"));
        return new ModelTurn(seq, List.of(new ToolCall("call_1_1", "read_file", "{\"path\":\"src/shop/Checkout.java\"}")),
                "Reading Checkout first.", usage, 0.0021, 0.0032, attempt);
    }

    @Test
    void aRetriedActivityReturnsWhatWasRecordedWithoutCallingTheModelAgain() {
        String runId = newRunId();
        ModelActivities model = activities(gateway(this::answer));
        var turn = turn(runId, 1, 1, List.of(), List.of("You have 19 turns left."));

        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        ModelTurn first = model.nextTurn(turn);
        ModelTurn retried = model.nextTurn(turn);

        assertThat(gatewayCalls).as("one model call for the seq").hasValue(1);
        assertThat(first.seq()).as("notes at seq, reply at seq + 1").isEqualTo(2);
        assertThat(retried.seq()).isEqualTo(2);
        assertThat(retried.toolCalls()).isEqualTo(first.toolCalls());
        assertThat(retried.text()).isEqualTo(first.text());
        assertThat(retried.usage()).as("usage comes back from the trace").isEqualTo(first.usage());
        assertThat(first.costUsd()).isEqualTo(0.0021);
        assertThat(retried.costUsd()).as("the attempt that recorded it was charged; this one spent nothing").isZero();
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
                Specs.limits(), "r1", List.of("ana"), false, "suite-bot");
        var outcome = new RunOutcome(RunOutcome.Status.CANCELLED, "hard deadline",
                new Findings(List.of("read_file src/shop/Checkout.java: ok"), "Reading Checkout first.", null,
                        0.0021, 0.0021), 0.0021, 0.50, 1);
        RunOutcome saved = records.saveOutcome(runId, spec, outcome);
        assertThat(records.saveOutcome(runId, spec, outcome.withSpend(9.99))).isEqualTo(saved);
        assertThat(JDBC.sql("select count(*) from run_outcomes where run_id = ?").param(runId)
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void aCallTheHarnessAnsweredIsRecordedAsItsToolResultBeforeTheModelIsAskedAgain() {
        String runId = newRunId();
        ModelActivities model = activities(gateway(this::answer));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        model.nextTurn(turn(runId, 1, 1, List.of(), List.of())); // reply at 1: call_1_1

        // The workflow refused call_1_1 itself: its result travels in the next turn, before the notes and the reply.
        var refused = new HarnessResult("call_1_1", "read_file", "Refused: read_file is not a tool of this run.");
        var next = turn(runId, 2, 2, List.of(refused), List.of("Time is nearly up."));
        ModelTurn second = model.nextTurn(next);
        ModelTurn retried = model.nextTurn(next);

        assertThat(second.seq()).as("result at 2, notes at 3, reply at 4").isEqualTo(4);
        assertThat(retried.seq()).isEqualTo(4);
        assertThat(gatewayCalls).hasValue(2);
        assertThat(record.all(runId)).extracting(RunRecord.Entry::seq, RunRecord.Entry::role).containsExactly(
                tuple(0, RunRecord.Role.USER), tuple(1, RunRecord.Role.ASSISTANT), tuple(2, RunRecord.Role.TOOL),
                tuple(3, RunRecord.Role.HARNESS), tuple(4, RunRecord.Role.ASSISTANT));
        // The model saw its call answered, by id, then the harness's note.
        List<ChatMessage> sent = requests.getLast().messages();
        assertThat(sent.subList(sent.size() - 3, sent.size())).containsExactly(
                ChatMessage.assistant("Reading Checkout first.", List.of(new ToolCall("call_1_1", "read_file",
                        "{\"path\":\"src/shop/Checkout.java\"}"))),
                ChatMessage.toolResult("call_1_1", "Refused: read_file is not a tool of this run."),
                ChatMessage.user("Harness: Time is nearly up."));
    }

    @Test
    void cancellingTheActivityInterruptsTheModelCallInFlight() throws Exception {
        String runId = newRunId();
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        ModelActivities model = activities(gateway((request, seq, attempt, charges) -> {
            started.countDown();
            try {
                Thread.sleep(Duration.ofMinutes(5)); // a provider call that would hang past the hard deadline
                throw new AssertionError("the call was never interrupted");
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw new ModelCallException(ModelCallException.Kind.SERVER_ERROR, "cancelled", 0, e);
            }
        }));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));

        var call = CompletableFuture.supplyAsync(
                () -> model.nextTurn(turn(runId, 1, 1, List.of(), List.of())));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        temporal.requestCancelActivity();

        assertThat(interrupted.await(10, TimeUnit.SECONDS)).as("the provider call's thread was interrupted").isTrue();
        assertThatThrownBy(() -> call.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(CanceledFailure.class);
        assertThat(record.at(runId, 1)).as("nothing recorded for a cancelled turn").isEmpty();
    }

    @Test
    void aReplyWithANulIsRecordedOnceNotFailedAndBoughtAgain() {
        String runId = newRunId();
        ModelActivities model = activities(gateway((request, seq, attempt, charges) -> {
            gatewayCalls.incrementAndGet();
            charges.usd += 0.001;
            return new ModelTurn(seq, List.of(new ToolCall("call_1_1", "read_file", "{\"path\":\"a\\u0000b\u0000\"}")),
                    "binary\u0000junk", Usage.NONE, 0.001, 0.001, attempt);
        }));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        var turn = turn(runId, 1, 1, List.of(), List.of());

        ModelTurn first = model.nextTurn(turn);
        ModelTurn retried = model.nextTurn(turn);

        assertThat(first.text()).isEqualTo("binary\uFFFDjunk");
        assertThat(first.toolCalls().getFirst().argumentsJson()).doesNotContain("\u0000");
        assertThat(retried.toolCalls()).isEqualTo(first.toolCalls());
        assertThat(gatewayCalls).as("paid once").hasValue(1);
        assertThat(record.at(runId, 1).orElseThrow().content()).isEqualTo("binary\uFFFDjunk");

        // The findings echo tool errors and model text too: the outcome is saved, not retried forever.
        var spec = new TaskSpec(runId, "ISSUE-101", new Requester("ana", Role.MAINTAINER), Audience.PRIVATE, SCOPE,
                Specs.limits(), "r1", List.of("ana"), false, "suite-bot");
        records.saveOutcome(runId, spec, new RunOutcome(RunOutcome.Status.INCOMPLETE, "stopped\u0000",
                new Findings(List.of("read_file a\u0000b: Error"), "junk\u0000", null, 0.001, 0.001), 0.001, 0.001, 1));
        assertThat(JDBC.sql("select findings::text from run_outcomes where run_id = ?").param(runId)
                .query(String.class).single()).contains("read_file a\uFFFDb: Error");
    }

    @Test
    void anAttemptDeclaresItsReservationBeforeItCallsAndAFailureSaysWhatItWasCharged() {
        String runId = newRunId();
        List<String> order = new CopyOnWriteArrayList<>();
        temporal.setActivityHeartbeatListener(Double.class, declared -> order.add("declared " + declared));
        ModelActivities model = activities(gateway((request, seq, attempt, charges) -> {
            order.add("called");
            charges.usd += 0.002; // billed, then the provider failed
            throw new ModelCallException(ModelCallException.Kind.SERVER_ERROR, "502 after the request was sent");
        }));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));

        assertThatThrownBy(() -> model.nextTurn(turn(runId, 1, 1, List.of(), List.of())))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(FailureTypes.MODEL_CALL_FAILED);
                    assertThat(failure.isNonRetryable()).as("another attempt may succeed").isFalse();
                    assertThat(failure.getDetails().get(Double.class)).isEqualTo(0.002);
                });
        // The reservation reached the server before the call: a worker that died mid-call is charged that.
        assertThat(order.getFirst()).isEqualTo("declared 0.5");
        assertThat(order).contains("called");
        // Never retried here: the workflow makes the next attempt (the options above would allow three).
        assertThat(order).filteredOn("called"::equals).hasSize(1);
    }

    /**
     * A tool call the provider couldn't parse is its own failure type, charged like any other, and leaves the record
     * as the workflow expects: the carried notes written, no reply at the reply's seq (the next turn starts there).
     */
    @Test
    void aToolCallTheProviderCouldNotParseIsTypedAsMalformedAndLeavesNoReply() {
        String runId = newRunId();
        ModelActivities model = activities(gateway((request, seq, attempt, charges) -> {
            charges.usd += 0.002;
            throw new ModelCallException(ModelCallException.Kind.MALFORMED_TOOL_CALL,
                    "Ollama could not parse the model's tool call (XML syntax error on line 3)");
        }));
        records.recordTask(new TaskRecord(runId, "ISSUE-101", null, false));
        var request = turn(runId, 1, 1, List.of(), List.of("Time is nearly up."));

        assertThatThrownBy(() -> model.nextTurn(request))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(FailureTypes.MODEL_TOOL_CALL_MALFORMED);
                    assertThat(failure.getDetails().get(Double.class)).isEqualTo(0.002);
                });
        assertThat(record.at(runId, 1)).get().extracting(RunRecord.Entry::role).isEqualTo(RunRecord.Role.HARNESS);
        assertThat(request.replySeq()).isEqualTo(2);
        assertThat(record.at(runId, request.replySeq())).isEmpty();
    }

    @Test
    void anExhaustedBudgetABadRequestOrAHarnessBugIsFinalAndARefusalBeforeTheCallCostsNothing() {
        String budgetRun = newRunId();
        String badRun = newRunId();
        String noTask = newRunId();
        ModelActivities model = activities((request, maxCostUsd) -> {
            gatewayCalls.incrementAndGet();
            if (request.runId().equals(budgetRun)) {
                throw new ModelGateway.BudgetExhaustedException("0.0004 left, one attempt costs 0.0011");
            }
            return gateway((r, seq, attempt, charges) -> {
                charges.usd += 0.001;
                throw new ModelCallException(ModelCallException.Kind.BAD_REQUEST, "tool schema rejected");
            }).reserve(request, maxCostUsd);
        });
        records.recordTask(new TaskRecord(budgetRun, "ISSUE-101", null, false));
        records.recordTask(new TaskRecord(badRun, "ISSUE-101", null, false));

        assertThatThrownBy(() -> model.nextTurn(new ModelTurnRequest(budgetRun, 1, 1, 1, 0.0004, List.of(),
                List.of(), SCOPE, Specs.limits(), false)))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(FailureTypes.BUDGET_EXHAUSTED);
                    assertThat(failure.isNonRetryable()).isTrue();
                    assertThat(failure.getDetails().get(Double.class)).as("refused before the call").isZero();
                });
        assertThatThrownBy(() -> model.nextTurn(turn(badRun, 1, 1, List.of(), List.of())))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(FailureTypes.MODEL_BAD_REQUEST);
                    assertThat(failure.isNonRetryable()).isTrue();
                    assertThat(failure.getDetails().get(Double.class)).isEqualTo(0.001);
                });
        // No task at seq 0: the harness is wrong, nothing is sent, nothing is charged, nothing is retried.
        assertThatThrownBy(() -> model.nextTurn(turn(noTask, 1, 1, List.of(), List.of())))
                .cause().isInstanceOfSatisfying(ApplicationFailure.class, failure -> {
                    assertThat(failure.getType()).isEqualTo(FailureTypes.HARNESS_BUG);
                    assertThat(failure.isNonRetryable()).isTrue();
                    assertThat(failure.getDetails().get(Double.class)).isZero();
                });
        assertThat(gatewayCalls).as("one attempt each, though three are allowed; none for the missing task")
                .hasValue(2);
    }

    /**
     * Seen live (WP8c): 14 local calls of ~$0.0001 each, every trace row rounded up to the micro-dollar, metered
     * $0.000007 more than the budget had counted, so a run that lost nothing showed a "reserved" figure below its spend.
     */
    @Test
    void meteredSpendIsWhatTheBudgetCountedNotMicroDollarRoundings() {
        String runId = newRunId();
        var trace = new JdbcTrace(JDBC);
        double counted = 0;
        for (int seq = 1; seq <= 14; seq++) {
            double cost = 0.0001 + seq * 0.0000013; // what the gateway charged each call (not micro-dollars)
            trace.record(new TraceEvent(runId, TraceEvent.Kind.MODEL_CALL, "qwen3.5:4b", seq, 1, "ok",
                    new Usage(1_000, 50, 900, 0, 1_000, 1_000), cost, null));
            counted += cost;
        }

        double metered = new Metering(JDBC).totals(runId).costUsd();

        assertThat(metered).as("never below what was charged").isGreaterThanOrEqualTo(counted);
        assertThat(metered - counted).as("and no rounding drift a report would show").isLessThan(1e-9);
    }
}
