package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.contracts.AdmissionActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ChangeActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.Decision;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurn;
import com.agenticsystemdesign.agentsandharnesses.contracts.ModelTurnRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Proposal;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RebaseResult;
import com.agenticsystemdesign.agentsandharnesses.contracts.RecordActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.RunOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.Snapshot;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskRecord;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolCall;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolOutcome;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.Usage;
import com.agenticsystemdesign.agentsandharnesses.contracts.Verdict;
import com.agenticsystemdesign.agentsandharnesses.contracts.VerifyActivities;
import com.agenticsystemdesign.agentsandharnesses.contracts.WorkspaceRef;
import com.agenticsystemdesign.agentsandharnesses.contracts.FailureTypes;
import io.temporal.activity.Activity;
import io.temporal.failure.ApplicationFailure;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory activity implementations for the workflow-logic tests: the workflows run on Temporal's test server,
 * the world behind the activities is these fakes. Each records what it was asked, for assertions.
 */
final class RunFakes {

    private RunFakes() {
    }

    // ── Model: a script of turns, walked per run (and per subagent).

    sealed interface Turn permits Reply, Slow, Hold, Fail, Dies { }

    record Reply(String text, List<ToolCall> calls, double costUsd) implements Turn { }

    /** Blocks, heartbeating, until the call is cancelled. */
    record Slow() implements Turn { }

    /** Blocks, heartbeating, until {@link Model#release()}; then finishes the task. */
    record Hold() implements Turn { }

    /**
     * The activity fails with this {@code ApplicationFailure} type; {@code chargedUsd} (or none) is what it reports it
     * was charged, as the real model activity does.
     */
    record Fail(String type, boolean retryable, Double chargedUsd) implements Turn {

        /** Fails for good, reporting nothing. */
        Fail(String type) {
            this(type, false, null);
        }
    }

    /**
     * The worker dies mid-call: the activity heartbeats {@code declaredUsd} (its reservation), then never again, so
     * the heartbeat timeout fails it.
     */
    record Dies(double declaredUsd) implements Turn { }

    static ToolCall call(String tool, String argumentsJson) {
        return new ToolCall(null, tool, argumentsJson);
    }

    static Reply calls(double costUsd, ToolCall... calls) {
        return new Reply("", List.of(calls), costUsd);
    }

    static Reply calls(ToolCall... calls) {
        return calls(0.001, calls);
    }

    static Reply says(String text) {
        return new Reply(text, List.of(), 0.001);
    }

    static Reply finishes(String summary) {
        return calls(call("finish_task", "{\"summary\":\"" + summary + "\"}"));
    }

    static Fail budgetExhausted() {
        return new Fail(FailureTypes.BUDGET_EXHAUSTED, false, 0.0);
    }

    static final class Model implements ModelActivities {

        private volatile List<Turn> main = List.of();
        private volatile List<Turn> subagent = List.of();
        private final Map<String, AtomicInteger> cursors = new ConcurrentHashMap<>();
        private final List<ModelTurnRequest> requests = Collections.synchronizedList(new ArrayList<>());
        private final CountDownLatch released = new CountDownLatch(1);
        private final AtomicInteger inFlight = new AtomicInteger();

        void script(Turn... turns) {
            main = List.of(turns);
        }

        void scriptSubagent(Turn... turns) {
            subagent = List.of(turns);
        }

        void release() {
            released.countDown();
        }

        /** Model calls running right now (a Slow or Hold turn counts until it ends). */
        int inFlight() {
            return inFlight.get();
        }

        List<ModelTurnRequest> requests(String runId) {
            synchronized (requests) {
                return requests.stream().filter(r -> r.runId().equals(runId)).toList();
            }
        }

        @Override
        public ModelTurn nextTurn(ModelTurnRequest request) {
            requests.add(request);
            List<Turn> turns = request.subagent() ? subagent : main;
            int index = cursors.computeIfAbsent(request.runId(), k -> new AtomicInteger()).getAndIncrement();
            if (index >= turns.size()) {
                throw ApplicationFailure.newNonRetryableFailure("the script has " + turns.size() + " turns",
                        "ScriptOver");
            }
            int seq = request.replySeq();
            return switch (turns.get(index)) {
                case Reply reply -> turn(seq, request, reply);
                case Fail fail -> throw fail(fail);
                case Dies dies -> {
                    Activity.getExecutionContext().heartbeat(dies.declaredUsd());
                    inFlight.incrementAndGet();
                    try {
                        Thread.sleep(Duration.ofSeconds(30)); // past the heartbeat timeout: the attempt is lost
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        inFlight.decrementAndGet();
                    }
                    throw new IllegalStateException("a dead worker's result is never seen");
                }
                case Slow ignored -> {
                    heartbeatWhile(() -> true);
                    throw new IllegalStateException("unreachable");
                }
                case Hold ignored -> {
                    heartbeatWhile(() -> released.getCount() > 0);
                    yield turn(seq, request, finishes("held, then done"));
                }
            };
        }

        private void heartbeatWhile(java.util.function.BooleanSupplier condition) {
            inFlight.incrementAndGet();
            try {
                while (condition.getAsBoolean()) {
                    Activity.getExecutionContext().heartbeat(null); // throws once the call is cancelled
                    Thread.sleep(50);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } finally {
                inFlight.decrementAndGet();
            }
        }

        private static ApplicationFailure fail(Fail fail) {
            Object[] details = fail.chargedUsd() == null ? new Object[0] : new Object[] {fail.chargedUsd()};
            return fail.retryable() ? ApplicationFailure.newFailure("scripted failure", fail.type(), details)
                    : ApplicationFailure.newNonRetryableFailure("scripted failure", fail.type(), details);
        }

        private static ModelTurn turn(int seq, ModelTurnRequest request, Reply reply) {
            List<ToolCall> calls = new ArrayList<>();
            for (int i = 0; i < reply.calls().size(); i++) {
                ToolCall c = reply.calls().get(i);
                calls.add(new ToolCall("call_" + request.turn() + "_" + (i + 1), c.name(), c.argumentsJson()));
            }
            return new ModelTurn(seq, calls, reply.text(), Usage.NONE, reply.costUsd(), reply.costUsd(),
                    request.attempt());
        }
    }

    // ── Tools: every call succeeds; its hash is tool + arguments (the workspace doesn't change the result).

    static final class Tools implements ToolActivities {

        final List<ToolRequest> requests = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger inFlight = new AtomicInteger();
        private final AtomicInteger maxInFlight = new AtomicInteger();
        private volatile long delayMillis;
        private volatile boolean editsFail;

        /** Every call takes this long (real time), so parallel calls overlap and deadlines can pass mid-call. */
        void delay(long millis) {
            delayMillis = millis;
        }

        /** Every edit_file activity fails for good (whether it recorded the edit first is unknown). */
        void failEditsForGood() {
            editsFail = true;
        }

        int maxInFlight() {
            return maxInFlight.get();
        }

        @Override
        public ToolOutcome run(ToolRequest request) {
            requests.add(request);
            maxInFlight.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                inFlight.decrementAndGet();
            }
            ToolCall call = request.call();
            boolean edit = ToolName.fromWire(call.name()).map(t -> !t.readOnly()).orElse(false);
            if (edit && editsFail) {
                throw ApplicationFailure.newNonRetryableFailure("the edit log could not be read back", "HarnessBug");
            }
            return new ToolOutcome(call.id(), ToolOutcome.Status.OK, call.name() + call.argumentsJson(), !edit, edit,
                    call.name() + " " + call.argumentsJson() + ": ok");
        }
    }

    // ── Changes: hash = base + edit count; publish and rebase results scripted.

    static final class Changes implements ChangeActivities {

        final List<Proposal> proposals = Collections.synchronizedList(new ArrayList<>());
        final List<Decision> decisions = Collections.synchronizedList(new ArrayList<>());
        final List<String> publishKeys = Collections.synchronizedList(new ArrayList<>());
        final List<String> rebasedOnto = Collections.synchronizedList(new ArrayList<>());
        private final Queue<PublishResult> publishResults = new ConcurrentLinkedQueue<>();
        private final AtomicInteger publishFailures = new AtomicInteger();
        private volatile String conflict;
        /** While set, {@code recordDecision} counts down {@code decisionEntered} and blocks until this opens. */
        private volatile CountDownLatch decisionGate;
        final CountDownLatch decisionEntered = new CountDownLatch(1);

        static String hash(WorkspaceRef ref) {
            return "h-" + ref.baseRevision() + "-" + ref.editCount();
        }

        /** The next publishes return these, then PUBLISHED. */
        void publishes(PublishResult... results) {
            publishResults.addAll(List.of(results));
        }

        /** The next {@code times} publish attempts fail as a code host that is down would (retryable). */
        void failPublishes(int times) {
            publishFailures.set(times);
        }

        /** Holds every {@code recordDecision} until the returned latch is counted down. */
        CountDownLatch holdDecisions() {
            decisionGate = new CountDownLatch(1);
            return decisionGate;
        }

        /** Every rebase finds this conflict. */
        void conflictOnRebase(String why) {
            conflict = why;
        }

        @Override
        public Snapshot snapshot(String runId, WorkspaceRef workspace) {
            return new Snapshot(hash(workspace), workspace.baseRevision(), workspace.editCount(), "diff");
        }

        @Override
        public void saveProposal(Proposal proposal) {
            proposals.add(proposal);
        }

        @Override
        public void recordDecision(Proposal proposal, Decision decision) {
            CountDownLatch gate = decisionGate;
            if (gate != null) {
                decisionEntered.countDown();
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
            decisions.add(decision);
        }

        @Override
        public PublishResult publish(String idempotencyKey, Proposal proposal, String approvedBy) {
            publishKeys.add(idempotencyKey);
            if (publishFailures.getAndDecrement() > 0) {
                throw ApplicationFailure.newFailure("the code host is down", "CodeHostDown");
            }
            PublishResult next = publishResults.poll();
            return next != null ? next
                    : new PublishResult(PublishResult.Kind.PUBLISHED, "rev-" + proposal.snapshotHash(), null);
        }

        @Override
        public RebaseResult rebase(String runId, WorkspaceRef workspace, String newBase) {
            rebasedOnto.add(newBase);
            if (conflict != null) {
                return new RebaseResult(RebaseResult.Kind.CONFLICT, workspace, conflict);
            }
            return new RebaseResult(RebaseResult.Kind.CLEAN,
                    new WorkspaceRef(workspace.editsRunId(), newBase, workspace.editCount()), null);
        }
    }

    // ── Verifier: scripted verdicts, then VERIFIED.

    static final class Verifier implements VerifyActivities {

        final List<String> verified = Collections.synchronizedList(new ArrayList<>());
        private final Queue<Verdict.Kind> verdicts = new ArrayDeque<>();

        synchronized void answers(Verdict.Kind... kinds) {
            verdicts.addAll(List.of(kinds));
        }

        @Override
        public synchronized Verdict verify(String issueId, String snapshotHash) {
            verified.add(snapshotHash);
            Verdict.Kind kind = verdicts.isEmpty() ? Verdict.Kind.VERIFIED : verdicts.poll();
            return new Verdict(kind, 5, kind == Verdict.Kind.VERIFIED ? 0 : 2, 0, "5 cases run");
        }
    }

    // ── Admission and records.

    static final class Admission implements AdmissionActivities {

        final Map<String, String> held = new ConcurrentHashMap<>();
        final List<String> acquired = Collections.synchronizedList(new ArrayList<>());
        final List<String> released = Collections.synchronizedList(new ArrayList<>());
        final Map<String, Long> expiresAt = new ConcurrentHashMap<>();
        final AtomicInteger releaseAttempts = new AtomicInteger();
        /** While set, every release fails as a database that is down would (retryable). */
        volatile boolean releasesFail;

        @Override
        public void acquireSlot(String requester, String runId, long expiresAtMillis) {
            held.put(runId, requester);
            acquired.add(runId);
            expiresAt.put(runId, expiresAtMillis);
        }

        @Override
        public void releaseSlot(String requester, String runId) {
            releaseAttempts.incrementAndGet();
            if (releasesFail) {
                throw ApplicationFailure.newFailure("the database is down", "DatabaseDown");
            }
            held.remove(runId);
            released.add(runId);
        }
    }

    static final class Records implements RecordActivities {

        final List<TaskRecord> tasks = Collections.synchronizedList(new ArrayList<>());
        final Map<String, RunOutcome> outcomes = new ConcurrentHashMap<>();
        final AtomicInteger saveAttempts = new AtomicInteger();
        /** While set, every save fails as a database that is down would (retryable). */
        volatile boolean savesFail;

        @Override
        public void recordTask(TaskRecord task) {
            tasks.add(task);
        }

        @Override
        public RunOutcome saveOutcome(String runId, TaskSpec spec, RunOutcome outcome) {
            saveAttempts.incrementAndGet();
            if (savesFail) {
                throw ApplicationFailure.newFailure("the database is down", "DatabaseDown");
            }
            outcomes.putIfAbsent(runId, outcome);
            return outcomes.get(runId);
        }
    }
}
