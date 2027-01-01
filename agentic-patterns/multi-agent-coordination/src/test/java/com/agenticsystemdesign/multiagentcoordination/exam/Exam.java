package com.agenticsystemdesign.multiagentcoordination.exam;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.multiagentcoordination.MillConfig;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.By;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Call;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Stop;
import com.agenticsystemdesign.multiagentcoordination.gateway.AgentProperties;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelAdapter;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelException;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelRequest;
import com.agenticsystemdesign.multiagentcoordination.gateway.ModelResponse;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.plan.Calls;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Plans;
import com.agenticsystemdesign.multiagentcoordination.plan.Version;
import com.agenticsystemdesign.multiagentcoordination.run.LimitException;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.LoggerFactory;

/**
 * Gives every letter to every version, and saves how each plan ended.
 *
 * <p>A call that fails, after the gateway's own retries, is no answer. Is the model away, or is it this letter? A plain letter
 * to one reader tells. If that fails as well, the exam stops, nothing is saved, and the next start carries on with this one. If it
 * is answered, the plan is made again, three times in all; then it is saved as what it is, and the exam goes on.
 *
 * <p>A plan that our own limit or our own mistake has ended is saved at once as that.
 */
final class Exam {

    static final List<Version> VERSIONS = List.of(Version.SHARED_MAP, Version.ONE_READER, Version.IN_TURN, Version.TEAM);
    /** For every start of every exam together: {@link Ledger}. */
    static final double BUDGET_USD = 0.15;
    private static final int TRIES = 3;
    private static final ExamLetter PLAIN = new ExamLetter("(is it there?)", "fewer", "We are 20, from six to nine. We'd like a "
            + "supper, and nothing else.", new Party(20, 18, 21, 1000), List.of("supper"), Map.of(), List.of());

    private final Mill mill;
    private final ModelAdapter model;
    private final AgentProperties agent;
    private final Ledger ledger;

    Exam(Mill mill, ModelAdapter model, AgentProperties agent, Ledger ledger) {
        this.mill = mill;
        this.model = model;
        this.agent = agent;
        this.ledger = ledger;
    }

    void sit(List<ExamLetter> letters, ResultsFile file) throws IOException {
        for (int i = 0; i < letters.size(); i++) {
            for (int j = 0; j < VERSIONS.size(); j++) { // who comes later finds more in the model's cache: so they take turns
                Version version = VERSIONS.get((i + j) % VERSIONS.size());
                if (!file.has(letters.get(i).id(), version)) {
                    file.add(plan(letters.get(i), version));
                }
            }
        }
    }

    private Result plan(ExamLetter letter, Version version) {
        List<Call> cameToNothing = new ArrayList<>();
        for (int tries = 1; ; tries++) {
            Result result = ask(letter, version, cameToNothing);
            if (result.stop() == null || result.stop().by() != By.MODEL) {
                return result;
            }
            if (result.stop().what().contains("returned 429")) { // too many calls at once: that isn't the letter, and it passes
                throw new IllegalStateException("%s %s has no answer (%s): nothing of it is saved, and the exam stops. Start again "
                        .formatted(letter.id(), version, result.stop().what()) + "in a few minutes to carry on.");
            }
            Result plain = ask(PLAIN, Version.ONE_READER, List.of());
            if (plain.stop() != null) {
                throw new IllegalStateException("%s %s has no answer (%s), and a plain letter has none either: nothing of it is "
                        .formatted(letter.id(), version, result.stop().what()) + "saved, and the exam stops. Start again to carry on.");
            }
            if (tries == TRIES) {
                return result;
            }
            cameToNothing.addAll(result.calls());
        }
    }

    /** Once. What earlier tries have sent is only passed on. */
    private Result ask(ExamLetter letter, Version version, List<Call> earlier) {
        String name = letter.id() + " " + version;
        Recorder recorder = new Recorder(name);
        List<String> away = Collections.synchronizedList(new ArrayList<>());
        List<String> refused = Collections.synchronizedList(new ArrayList<>());
        ModelGateway gateway = new ModelGateway(recorder, agent.model().price(), agent.model().contextWindow(), agent.retry()) {
            @Override
            public ModelResponse complete(Run run, ModelRequest request) {
                try {
                    return super.complete(run, request);
                } catch (ModelException e) { // after the last retry
                    away.add(e.getMessage());
                    throw e;
                } catch (LimitException e) {
                    refused.add(e.limit().name());
                    throw e;
                }
            }
        };
        List<String> onTheWay = Collections.synchronizedList(new ArrayList<>());
        long start = System.nanoTime();
        Plan plan;
        List<String> mistakes;
        try (Mistakes ours = new Mistakes()) {
            plan = Plans.run(MillConfig.versions(mill, gateway).of(version, new Run(name, agent.budgetUsd(), agent.maxSteps()),
                    onTheWay::add), new Sheet(new Rules(mill), letter.request(), letter.party()));
            mistakes = ours.seen();
        }
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        if (ledger.isFull()) {
            throw new IllegalStateException(ledger + ": the next call could go over, so " + name + " isn't saved, and the exam "
                    + "stops. A new ledger starts when somebody moves this one away.");
        }
        Stop stop = !mistakes.isEmpty() ? new Stop(By.OUR_MISTAKE, mistakes.getFirst())
                : !away.isEmpty() ? new Stop(By.MODEL, away.getFirst())
                : !refused.isEmpty() ? new Stop(By.OUR_LIMIT, refused.getFirst()) : null;
        return Result.of(letter.id(), version, plan, stop, recorder.calls(), earlier, List.copyOf(onTheWay), waited);
    }

    /** Whatever the program calls a mistake of ours in its log, in a call or outside, also if a later look has made it good. */
    private static final class Mistakes implements AutoCloseable {

        private final Logger log = (Logger) LoggerFactory.getLogger(Calls.class);
        private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

        Mistakes() {
            if (!log.isErrorEnabled()) {
                throw new IllegalStateException("the log of " + Calls.class.getSimpleName() + " is off: no mistake would show");
            }
            lines.start();
            log.addAppender(lines);
        }

        List<String> seen() {
            return lines.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }

        @Override
        public void close() {
            log.detachAppender(lines);
        }
    }

    /** Writes the cost of each call down before its answer is used, and keeps every call in the order in which they came back. */
    private final class Recorder implements ModelAdapter {

        private final String name;
        private final List<Call> calls = Collections.synchronizedList(new ArrayList<>());

        Recorder(String name) {
            this.name = name;
        }

        @Override
        public ModelResponse complete(ModelRequest request) {
            double worstUsd = agent.model().price().worstCase(estimateInput(request), request.maxOutputTokens());
            int call = ledger.reserve(name + " " + request.purpose(), worstUsd);
            long start = System.nanoTime();
            try {
                ModelResponse reply = model.complete(request);
                // without a count it isn't free: as in the gateway
                double usd = reply.usage().inputTokens() > 0 ? agent.model().price().cost(reply.usage()) : worstUsd;
                ledger.settle(call, usd);
                calls.add(new Call(request.purpose(), reply.content(), reply.finishReason(), null, reply.usage().inputTokens(),
                        reply.usage().cachedInputTokens(), reply.usage().outputTokens(),
                        reply.modelMs() < 0 ? since(start) : reply.modelMs(), usd));
                return reply;
            } catch (ModelException e) { // it may have been paid for: its first line stays
                calls.add(new Call(request.purpose(), "", null, e.getMessage(), 0, 0, 0, since(start), worstUsd));
                throw e;
            }
        }

        private static long since(long start) {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        }

        List<Call> calls() {
            synchronized (calls) {
                return List.copyOf(calls);
            }
        }

        @Override
        public int estimateInput(ModelRequest request) {
            return model.estimateInput(request);
        }

        @Override
        public String dollars() {
            return model.dollars();
        }

        @Override
        public String model() {
            return model.model();
        }
    }
}
