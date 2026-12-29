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
import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/** Asks every version the same questions, and saves what came. Then the programs and queries run on another month. */
final class Exam {

    enum Version {
        PLAIN("Without the fix: rows into the context"), QUERY("The rival: one query"), PROGRAM("The module: a program");

        final String title;

        Version(String title) {
            this.title = title;
        }
    }

    /** Only what is plain to see. Whether an answer is right, a reader says. */
    enum Outcome { ANSWER, SAYS_IT_CANT, NO_ANSWER }

    /**
     * @param month  1, or 2 for the same code on the other month's rows, without a model
     * @param text   the answer, or why there is none
     * @param code   the program or query behind it, or null
     * @param stops  why the ones before it stopped
     */
    record Result(String id, Version version, int month, Outcome outcome, String text, String code, List<String> stops,
                  Cost cost) { }

    record Cost(int calls, double seconds, long inputTokens, long outputTokens, double usd) {

        static final Cost NOTHING = new Cost(0, 0, 0, 0, 0);

        static Cost of(Run run) {
            return new Cost(run.totals().calls(), sum(run, "latencyMs") / 1000, (long) sum(run, "inputTokens"),
                    (long) sum(run, "outputTokens"), run.totals().costUsd());
        }

        private static double sum(Run run, String field) {
            return run.trace().stream().map(event -> event.data().get(field)).filter(Objects::nonNull)
                    .mapToDouble(value -> ((Number) value).doubleValue()).sum();
        }
    }

    /** There is no Docker: that says nothing about a model, so nothing is saved. */
    static final class NoSandbox extends RuntimeException {

        NoSandbox() {
            super("no sandbox: start Docker, and start the exam again");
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

    /** What has a result already isn't asked again. The order comes from the saved seed, so it is the same at every start. */
    void sit(ExamSet set, Results.Setup now) {
        Results.Setup setup = results.begin(now);
        List<Runnable> all = new ArrayList<>();
        for (Question question : set.questions()) {
            for (Version version : question.versions()) {
                all.add(() -> {
                    if (!results.has(question.id(), version, 1)) {
                        results.save(patiently(question, version));
                    }
                });
            }
        }
        Collections.shuffle(all, new Random(setup.seed()));
        all.forEach(Runnable::run);
    }

    /** Whoever was right by luck in one month is wrong in the other. No model is asked. */
    void repeat(Language queriesOnTheSecondMonth, Language programsOnTheSecondMonth) {
        for (Result one : results.results()) {
            if (one.month() == 1 && one.outcome() == Outcome.ANSWER && one.version() != Version.PLAIN
                    && !results.has(one.id(), one.version(), 2)) {
                Attempt again = (one.version() == Version.QUERY ? queriesOnTheSecondMonth : programsOnTheSecondMonth)
                        .run(one.code());
                if (again.ending() == Ending.NO_SANDBOX) {
                    throw new NoSandbox();
                }
                results.save(new Result(one.id(), one.version(), 2, again.finished() ? Outcome.ANSWER : Outcome.NO_ANSWER,
                        again.finished() ? again.printed() : again.stop(), one.code(), List.of(), Cost.NOTHING));
            }
        }
    }

    /**
     * What fails is tried again from the beginning. If the model is away, that says nothing about the question: nothing is
     * saved, and after four times the exam stops. If it is there, and this question fails four times nevertheless, then
     * that is what came of it.
     */
    private Result patiently(Question question, Version version) {
        int away = 0;
        int failed = 0;
        while (true) {
            Run run = runs.start();
            ModelException why;
            results.starts(run);
            try {
                return ask(question, version, run);
            } catch (ModelException e) {
                why = e;
            } finally {
                results.ends(run);
            }
            sleep();
            boolean isThere = isThere();
            if (!isThere && ++away == TRIES) {
                throw why;
            }
            if (isThere && ++failed == TRIES) {
                return new Result(question.id(), version, 1, Outcome.NO_ANSWER, why.getMessage(), null, List.of(),
                        Cost.of(run));
            }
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

    private Result ask(Question question, Version version, Run run) {
        try {
            Answer answer = switch (version) {
                case PLAIN -> plain.ask(run, question.question());
                case QUERY -> new Analyst(gateway).answer(run, question.question(), queries);
                case PROGRAM -> new Analyst(gateway).answer(run, question.question(), programs);
            };
            return result(question, version, run, answer);
        } catch (LimitException e) {
            if (run.trace().stream().anyMatch(event -> "RETRYABLE".equals(event.data().get("outcome")))) {
                // the retries used up the run: that isn't the model's fault
                throw new ModelException(ModelException.Kind.RETRYABLE, "outages used up the run's limits", e);
            }
            return new Result(question.id(), version, 1, Outcome.NO_ANSWER, e.getMessage(), null, List.of(), Cost.of(run));
        }
    }

    static Result result(Question question, Version version, Run run, Answer answer) {
        List<String> stops = answer.tries().stream().filter(one -> !one.finished())
                .map(one -> one.stop() == null ? "nothing was written" : one.stop()).toList();
        Outcome outcome = switch (answer.kind()) {
            case PRINTED -> Outcome.ANSWER;
            case SAID -> answer.text().strip().matches("(?s)Can['’]t tell:.*") ? Outcome.SAYS_IT_CANT : Outcome.ANSWER;
            case CANT_TELL -> Outcome.SAYS_IT_CANT;
            case NONE -> Outcome.NO_ANSWER;
            case NO_SANDBOX -> throw new NoSandbox();
        };
        return new Result(question.id(), version, 1, outcome,
                outcome == Outcome.NO_ANSWER ? "empty, cut off, or every try stopped" : answer.text(),
                answer.tries().isEmpty() ? null : answer.tries().getLast().code(), stops, Cost.of(run));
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
