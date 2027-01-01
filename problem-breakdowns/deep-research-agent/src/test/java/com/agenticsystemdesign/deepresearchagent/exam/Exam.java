package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.exam.Asking.Said;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Call;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.AgentProperties;
import com.agenticsystemdesign.deepresearchagent.gateway.Message;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelAdapter;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Stream;

/**
 * Asks every version every question, and the two that take no list every decision, and saves what came of each.
 *
 * <p>A call that fails, after the gateway's own retries, is no answer. Is the model away, or is it this question? One word to
 * the model tells. If that fails as well, the exam stops, nothing is saved, and the next start carries on with this one. If it is
 * answered, the question is asked again, three times in all; then it is saved as what it is, and the exam goes on.
 *
 * <p>What our own limit has ended is saved at once as that. So is a mistake of ours, and then the exam stops: the rest would only
 * be paid for and asked again after the repair.
 */
final class Exam {

    /** For the local model, and for Claude Haiku 5.5: {@link Sitting}. */
    static final double BUDGET_USD = 0.40;
    static final List<Who> ON_A_QUESTION = List.of(Who.PLAIN_AGENT, Who.CAREFUL_AGENT, Who.ONE_PROMPT, Who.MODULE);
    static final List<Who> ON_A_DECISION = List.of(Who.AGENT_ALONE, Who.PROPOSER);
    private static final int TRIES = 3;

    private final IntFunction<ModelAdapter> models;
    private final AgentProperties agent;
    private final Ledger ledger;
    private final List<Who> asked;

    /** Everybody is asked. */
    Exam(IntFunction<ModelAdapter> models, AgentProperties agent, Ledger ledger) {
        this(models, agent, ledger, Stream.concat(ON_A_QUESTION.stream(), ON_A_DECISION.stream()).toList());
    }

    /**
     * @param models the model, for a window of so many tokens
     * @param agent  as {@link Sitting#settings} has it
     * @param asked  who answers; for the others nothing is saved
     */
    Exam(IntFunction<ModelAdapter> models, AgentProperties agent, Ledger ledger, List<Who> asked) {
        if (!agent.model().price().equals(agent.price())) { // at the shadow price the cap would let through twenty times as much
            throw new IllegalArgumentException("the exam has to pay with the price of the model that is asked");
        }
        this.models = models;
        this.agent = agent;
        this.ledger = ledger;
        this.asked = asked;
    }

    void sit(List<ExamQuestion> questions, List<Decision> decisions, ResultsFile file) throws IOException {
        List<Who> onAQuestion = ON_A_QUESTION.stream().filter(asked::contains).toList();
        for (int i = 0; i < questions.size(); i++) {
            ExamQuestion question = questions.get(i);
            for (int j = 0; j < onAQuestion.size(); j++) { // who comes later finds more in the model's cache: they take turns
                Who who = onAQuestion.get((i + j) % onAQuestion.size());
                answer(question.id(), who, asking -> asking.question(question, who), file);
            }
        }
        for (Decision decision : decisions) {
            for (Who who : ON_A_DECISION.stream().filter(asked::contains).toList()) {
                answer(decision.id(), who, asking -> asking.decision(decision, who), file);
            }
        }
    }

    private void answer(String of, Who who, Function<Asking, Said> ask, ResultsFile file) throws IOException {
        if (file.has(of, who)) {
            return;
        }
        List<Call> cameToNothing = new ArrayList<>();
        for (int tries = 1; ; tries++) {
            Result result = once(of, who, ask, cameToNothing);
            if (result.stop() == null || result.stop().by() != By.MODEL) {
                file.add(result);
                if (result.stop() != null && result.stop().by() == By.OUR_MISTAKE) {
                    throw new IllegalStateException("%s %s: a mistake of ours, %s. It is saved as that, and the exam stops. Mend it, and "
                            .formatted(of, who, result.stop().what()) + "everything is asked anew. Or start again, and it carries on "
                            + "behind this one.");
                }
                return;
            }
            if (result.stop().what().matches("(?s).*returned (429|529).*")) { // too much at once, here or there: that isn't the question, and it passes
                throw new IllegalStateException("%s %s has no answer (%s): nothing of it is saved, and the exam stops. Start again "
                        .formatted(of, who, result.stop().what()) + "in a few minutes to carry on.");
            }
            Result oneWord = once("(is it there?)", who, Exam::oneWord, List.of());
            if (oneWord.stop() != null) {
                throw new IllegalStateException("%s %s has no answer (%s), and one word gets none either: nothing of it is saved, "
                        .formatted(of, who, result.stop().what()) + "and the exam stops. Start again to carry on.");
            }
            if (tries == TRIES) {
                file.add(result);
                return;
            }
            cameToNothing.addAll(result.calls());
        }
    }

    private static Said oneWord(Asking asking) {
        asking.wide().complete(asking.run(), new ModelRequest("one word", List.of(Message.user("Say yes.")), 5, null));
        return new Said(null, "", 0, null, List.of(), List.of(), List.of(), null);
    }

    /** Once. What earlier tries have sent is only passed on. */
    private Result once(String of, Who who, Function<Asking, Said> ask, List<Call> earlier) {
        String name = of + " " + who;
        List<Call> calls = new ArrayList<>();
        Asking asking = new Asking(gateway(name, agent.model().contextWindow(), calls),
                gateway(name, agent.model().wideWindow(), calls), new Run(name, agent.budgetUsd(), agent.maxSteps()));
        long start = System.nanoTime();
        Said said;
        try {
            said = ask.apply(asking);
        } catch (LimitException e) {
            said = stopped(By.OUR_LIMIT, e.limit().name());
        } catch (ModelException e) {
            said = stopped(By.MODEL, e.getMessage());
        } catch (RuntimeException e) { // its text may hold what a page or a library says
            said = stopped(By.OUR_MISTAKE, e.getClass().getSimpleName() + Stream.of(e.getStackTrace()).map(Object::toString)
                    .filter(place -> place.contains("deepresearchagent")).findFirst().map(place -> " at " + place).orElse(""));
        }
        if (ledger.isFull()) {
            throw new IllegalStateException(ledger + ": the next call could go over, so " + name + " isn't saved, and the exam "
                    + "stops. A new ledger starts when somebody moves this one away.");
        }
        Stop stop = said.stop() == null && isCutOff(who, said, calls) ? new Stop(By.OUR_LIMIT, "a reply was cut off") : said.stop();
        if (stop != null && stop.by() == By.MODEL && !calls.isEmpty() && calls.getLast().error() != null) {
            stop = new Stop(By.MODEL, calls.getLast().error());
        }
        return new Result(of, who, stop, said.says(), said.sources(), said.codeSays(), said.places(), said.searches(),
                said.opened(), said.text(), List.copyOf(calls), List.copyOf(earlier),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    /**
     * It has no answer, and a reply that our limit cut off is why. For the versions to compare with, {@code rivals} says so itself.
     * A report in which one page couldn't be read is an answer, and the app gives the same one: it is graded as what it is, or a
     * silent mistake of this module's would be called ours. An agent whose turn ended in the middle of its thinking hasn't said that it
     * has read enough: we have stopped it, also if it had opened a page.
     */
    private static boolean isCutOff(Who who, Said said, List<Call> calls) {
        if (calls.stream().anyMatch(call -> call.what().equals("agent") && call.finish() == FinishReason.LENGTH && call.thinking() > 0
                && call.reply().isBlank())) {
            return true;
        }
        return (who == Who.MODULE || who == Who.PROPOSER) && said.says().equals("NO_USABLE_REPLY") && calls.stream().anyMatch(call -> call.finish() == FinishReason.LENGTH);
    }

    private static Said stopped(By by, String what) {
        return new Said(new Stop(by, what), "STOPPED", 0, null, List.of(), List.of(), List.of(), null);
    }

    private ModelGateway gateway(String name, int window, List<Call> calls) {
        return new ModelGateway(new Recorder(models.apply(window), name, calls), agent.model().price(), window, agent.retry());
    }

    /** Writes the cost of each call down before its answer is used, and keeps every call, one after the other. */
    private final class Recorder implements ModelAdapter {

        private final ModelAdapter model;
        private final String name;
        private final List<Call> calls;

        Recorder(ModelAdapter model, String name, List<Call> calls) {
            this.model = model;
            this.name = name;
            this.calls = calls;
        }

        @Override
        public ModelResponse complete(ModelRequest request) {
            double worstUsd = agent.model().price().worstCase(estimateInput(request), mostOutput(request));
            int call = ledger.reserve(name + " " + request.purpose(), worstUsd);
            long start = System.nanoTime();
            try {
                ModelResponse reply = model.complete(request);
                // without a count it isn't free: as in the gateway
                double usd = reply.usage().inputTokens() > 0 ? agent.model().price().cost(reply.usage()) : worstUsd;
                ledger.settle(call, usd);
                calls.add(new Call(request.purpose(), inFull(reply), reply.finishReason(), null, reply.usage().inputTokens(),
                        reply.usage().cachedInputTokens(), reply.usage().outputTokens(), reply.usage().thinkingTokens(),
                        reply.modelMs() < 0 ? since(start) : reply.modelMs(), usd));
                return reply;
            } catch (ModelException e) { // it may have been paid for: its first line stays
                calls.add(new Call(request.purpose(), "", null, e.getMessage(), 0, 0, 0, since(start), worstUsd));
                throw e;
            }
        }

        private static String inFull(ModelResponse reply) {
            return reply.content() + reply.toolCalls().stream().map(call -> "\n" + call.name() + " " + call.rawArguments())
                    .reduce("", String::concat);
        }

        private static long since(long start) {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        }

        @Override
        public int estimateInput(ModelRequest request) {
            return model.estimateInput(request);
        }

        @Override
        public int mostOutput(ModelRequest request) {
            return model.mostOutput(request);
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
