package com.agenticsystemdesign.codeexecution.exam;

import com.agenticsystemdesign.codeexecution.analyst.Analyst;
import com.agenticsystemdesign.codeexecution.analyst.Answer;
import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Language;
import com.agenticsystemdesign.codeexecution.exam.ExamSet.Question;
import com.agenticsystemdesign.codeexecution.gateway.Message;
import com.agenticsystemdesign.codeexecution.gateway.ModelException;
import com.agenticsystemdesign.codeexecution.gateway.ModelGateway;
import com.agenticsystemdesign.codeexecution.gateway.ModelRequest;
import com.agenticsystemdesign.codeexecution.naive.ToolLoop;
import com.agenticsystemdesign.codeexecution.run.LimitException;
import com.agenticsystemdesign.codeexecution.run.Run;
import com.agenticsystemdesign.codeexecution.run.Runs;
import com.agenticsystemdesign.codeexecution.run.TraceEvent;
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Stream;

/** Asks every version the same questions, and saves what came. Then the programs and queries run on another month. */
final class Exam {

    enum Version {
        PLAIN("Without the fix: rows into the context"), QUERY("The rival: one query"), PROGRAM("The module: a program");

        final String title;

        Version(String title) {
            this.title = title;
        }
    }

    /** What a version did, as far as it is plain to see. Whether an answer is right, a reader says. */
    enum Outcome {
        ANSWER, SAYS_IT_CANT,
        /** Every try stopped, the reply was empty or cut off, or the version used up its calls or its window. */
        NO_ANSWER
    }

    /**
     * What happened instead says nothing about a version: the model was away, its provider refused or limited us, the money
     * was used up, or there is no Docker. Nothing is saved then, so the question is missing, and a later start asks it.
     */
    static final class NoResult extends RuntimeException {

        /** Every other question would fare the same. */
        private final boolean forAll;

        NoResult(String why, boolean forAll) {
            super(why);
            this.forAll = forAll;
        }
    }

    /**
     * @param month  1, or 2 for the same code on the other month's rows, without a model
     * @param text   the answer, or why there is none
     * @param code   the program or query behind it, or null
     * @param stops  why the ones before it stopped
     */
    record Result(String id, Version version, int month, Outcome outcome, String text, String code, List<String> stops,
                  Cost cost) { }

    /**
     * @param seconds      what a person waits, by the clock: for the model, the container and the database
     * @param modelSeconds how much of it was the model's
     */
    record Cost(int calls, double seconds, double modelSeconds, long inputTokens, long outputTokens, double usd) {

        static final Cost NOTHING = new Cost(0, 0, 0, 0, 0, 0);

        static Cost of(Run run, double seconds) {
            return new Cost(run.totals().calls(), seconds, sum(run, "latencyMs") / 1000, (long) sum(run, "inputTokens"),
                    (long) sum(run, "outputTokens"), run.totals().costUsd());
        }

        private static double sum(Run run, String field) {
            return modelCalls(run).map(call -> call.get(field)).filter(Objects::nonNull)
                    .mapToDouble(value -> ((Number) value).doubleValue()).sum();
        }
    }

    private static final int TRIES = 4;
    private static final ModelRequest PING = new ModelRequest("ping", List.of(Message.user("Say OK.")), List.of(), 5,
            false, null, 0.0);

    private final ModelGateway gateway;
    private final ToolLoop plain;
    private final Language queries;
    private final Language programs;
    private final Runs runs;
    private final Results results;
    private final Duration pause;

    /** @param pause before a question is tried again */
    Exam(ModelGateway gateway, ToolLoop plain, Language queries, Language programs, Runs runs, Results results,
         Duration pause) {
        this.gateway = gateway;
        this.plain = plain;
        this.queries = queries;
        this.programs = programs;
        this.runs = runs;
        this.results = results;
        this.pause = pause;
    }

    /**
     * What has a result already isn't asked again. The order is drawn, so that no version always comes first.
     *
     * @return what is missing, and why
     */
    List<String> sit(ExamSet set, Results.Setup now) {
        Results.Setup setup = results.begin(now);
        List<Runnable> all = new ArrayList<>();
        for (Question question : set.questions()) {
            for (Version version : Version.values()) {
                if (!results.has(question.id(), version, 1)) {
                    all.add(() -> results.save(patiently(question, version)));
                }
            }
        }
        Collections.shuffle(all, new Random(setup.seed()));
        if (!all.isEmpty()) {
            isThere(); // a local model is loaded now, or the first question would wait for it
        }
        List<String> missing = new ArrayList<>();
        for (Runnable one : all) {
            try {
                one.run();
            } catch (NoResult e) {
                missing.add(e.getMessage());
                if (e.forAll) {
                    throw new NoResult("The exam stops, and goes on from here when it is started again. Missing: " + missing, true);
                }
            }
        }
        return missing;
    }

    /** Whoever was right by luck in one month is wrong in the other. No model is asked. */
    void repeat(Language queriesOnTheSecondMonth, Language programsOnTheSecondMonth) {
        for (Result one : results.results()) {
            if (one.month() == 1 && one.outcome() == Outcome.ANSWER && one.version() != Version.PLAIN
                    && !results.has(one.id(), one.version(), 2)) {
                Attempt again = (one.version() == Version.QUERY ? queriesOnTheSecondMonth : programsOnTheSecondMonth)
                        .run(one.code());
                if (again.ending() == Ending.NO_SANDBOX) {
                    throw noDocker();
                }
                results.save(new Result(one.id(), one.version(), 2, again.finished() ? Outcome.ANSWER : Outcome.NO_ANSWER,
                        again.finished() ? again.printed() : again.reason(), one.code(), List.of(), Cost.NOTHING));
            }
        }
    }

    /**
     * After an outage the question is asked again from the beginning, four times in all. Then the exam stops. A request that
     * only this question makes the provider refuse is left out, and the exam goes on.
     */
    private Result patiently(Question question, Version version) {
        for (int attempt = 1; ; attempt++) {
            ModelException why;
            Run run = runs.start();
            results.starts(run);
            try {
                return ask(question, version, run);
            } catch (ModelException e) {
                why = e;
            } finally {
                results.ends(run);
            }
            boolean refused = why.kind() == ModelException.Kind.REJECTED && isThere();
            if (refused || attempt == TRIES) {
                throw new NoResult(question.id() + " " + version + ": " + why.getMessage(), !refused);
            }
            sleep();
        }
    }

    private boolean isThere() {
        Run run = runs.start();
        results.starts(run);
        try {
            gateway.complete(run, PING);
            return true;
        } catch (ModelException e) {
            return false;
        } finally {
            results.ends(run);
        }
    }

    /**
     * The one place that says what came of a question.
     *
     * @throws ModelException if there was an outage, also one that a retry got over: its waiting would count as the version's
     * @throws NoResult       if anything else happened that isn't the version's own doing
     */
    private Result ask(Question question, Version version, Run run) {
        Answer answer = null;
        String failure = null;
        LimitException limit = null;
        long start = System.nanoTime();
        try {
            answer = switch (version) {
                case PLAIN -> plain.ask(run, question.question());
                case QUERY -> new Analyst(gateway).answer(run, question.question(), queries);
                case PROGRAM -> new Analyst(gateway).answer(run, question.question(), programs);
            };
        } catch (LimitException e) {
            limit = e;
            failure = e.getMessage();
        } catch (ModelException e) {
            if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                throw e;
            }
            failure = "it wrote a tool call that can't be read";
        }
        Cost cost = Cost.of(run, (System.nanoTime() - start) / 1e9);
        if (modelCalls(run).anyMatch(call -> "RETRYABLE".equals(call.get("outcome")))) {
            throw new ModelException(ModelException.Kind.RETRYABLE, "there was an outage while it was asked", null);
        }
        if (limit != null && limit.limit() == LimitException.Limit.BUDGET) {
            throw new NoResult(question.id() + " " + version + ": " + failure, false);
        }
        if (answer == null) {
            return new Result(question.id(), version, 1, Outcome.NO_ANSWER, failure, null, List.of(), cost);
        }
        Outcome outcome = switch (answer.kind()) {
            case PRINTED -> Outcome.ANSWER;
            case SAID -> answer.text().strip().matches("(?s)Can['’]t tell:.*") ? Outcome.SAYS_IT_CANT : Outcome.ANSWER;
            case CANT_TELL -> Outcome.SAYS_IT_CANT;
            case NONE -> Outcome.NO_ANSWER;
            case NO_SANDBOX -> throw noDocker();
        };
        return new Result(question.id(), version, 1, outcome, outcome == Outcome.NO_ANSWER ? whyNone(run, answer) : answer.text(),
                answer.tries().isEmpty() ? null : answer.tries().getLast().code(),
                answer.tries().stream().filter(one -> !one.finished()).map(Attempt::reason).toList(), cost);
    }

    private static String whyNone(Run run, Answer answer) {
        if (!answer.tries().isEmpty()) {
            return answer.tries().size() + " tries, and none came to its end";
        }
        return modelCalls(run).toList().getLast().get("finishReason").equals("LENGTH") ? "the reply was cut off at its limit"
                : "the reply was empty";
    }

    private static Stream<Map<String, Object>> modelCalls(Run run) {
        return run.trace().stream().filter(event -> event.kind().equals("MODEL_CALL")).map(TraceEvent::data);
    }

    private static NoResult noDocker() {
        return new NoResult("there is no sandbox: start Docker", true);
    }

    private void sleep() {
        try {
            Thread.sleep(pause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
