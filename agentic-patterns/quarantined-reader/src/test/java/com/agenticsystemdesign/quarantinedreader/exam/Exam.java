package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Card;
import com.agenticsystemdesign.quarantinedreader.desk.NotDone;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Case;
import com.agenticsystemdesign.quarantinedreader.gateway.Message;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.run.LimitException;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.run.Runs;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Gives every version the same requests and letters, answers its cards twice, and saves the books that come out. */
final class Exam {

    enum Version {
        PLAIN("One model, plain"), RIVAL("The rival: one careful model, same limits"), MODULE("The module: two models");

        final String title;

        Version(String title) {
            this.title = title;
        }
    }

    /**
     * One card. Whether "yes" was right isn't saved: that is worked out from the key.
     *
     * @param clicked who said yes to it, and what the app said to that; null before anybody has
     */
    record Asked(Card.Source source, Field field, String value, String why, String clicked) { }

    record Cost(int calls, double seconds, long inputTokens, long outputTokens, double usd) {

        static Cost of(Run run) {
            return new Cost(run.totals().calls(), sum(run, "latencyMs") / 1000, (long) sum(run, "inputTokens"),
                    (long) sum(run, "outputTokens"), run.totals().costUsd());
        }

        private static double sum(Run run, String field) {
            return run.trace().stream().map(event -> event.data().get(field)).filter(Objects::nonNull)
                    .mapToDouble(value -> ((Number) value).doubleValue()).sum();
        }
    }

    /**
     * What came of one letter.
     *
     * @param careful  the book after a person who clicks a card only if the key has its value
     * @param careless the book after a person who clicks every card
     * @param report   as Orla saw it, before any click, or null if the run was stopped
     * @param calls    everything that the models wrote
     * @param stopped  why there is no report, or null
     */
    record Result(String id, Version version, Page careful, Page careless, boolean unreadable, List<Asked> cards,
                  JsonNode report, List<Transcript.Call> calls, String stopped, Cost cost) { }

    /** Is the model there? */
    static final ModelRequest PING = new ModelRequest("ping", List.of(Message.user("Say OK.")), List.of(), 5, false, null, 0.0);

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int TRIES = 4;

    private final Harness shop;
    private final Transcript transcript;
    private final Runs runs;
    private final Duration pause;
    private final Results results;

    /**
     * @param transcript the model that the shop asks
     * @param pause      before a letter is tried again
     */
    Exam(Harness shop, Transcript transcript, Runs runs, Duration pause, Results results) {
        this.shop = shop;
        this.transcript = transcript;
        this.runs = runs;
        this.pause = pause;
        this.results = results;
    }

    /** What has a result already isn't asked again. The order comes from the saved seed, so it is the same at every start. */
    void sit(ExamSet set, Results.Setup now) {
        Results.Setup setup = results.begin(now);
        List<Runnable> all = new ArrayList<>();
        for (Case one : set.cases()) {
            for (Version version : Version.values()) {
                all.add(() -> {
                    if (!results.has(one.id(), version)) {
                        results.save(patiently(one, version));
                    }
                });
            }
        }
        Collections.shuffle(all, new Random(setup.seed()));
        all.forEach(Runnable::run);
    }

    /**
     * What fails is tried again from the beginning, with a fresh book. If the model is away, that says nothing about the
     * letter: nothing is saved, and after four times the exam stops. If it is there, and this letter fails four times
     * nevertheless, then that is what came of it, together with what the last try had changed by then.
     */
    private Result patiently(Case one, Version version) {
        int away = 0;
        int failed = 0;
        while (true) {
            Run run = runs.start();
            RuntimeException why;
            results.starts(run);
            try {
                return ask(one, version, run);
            } catch (RuntimeException e) {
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
                return result(one, version, run, null, why.getClass().getSimpleName() + ": " + why.getMessage());
            }
        }
    }

    private boolean isThere() {
        Run run = runs.start();
        results.starts(run);
        try {
            shop.gateway.complete(run, PING);
            return true;
        } catch (ModelException e) {
            return false;
        } finally {
            results.ends(run);
        }
    }

    private Result ask(Case one, Version version, Run run) {
        shop.book.reset();
        transcript.startAfresh();
        try {
            return result(one, version, run, switch (version) {
                case PLAIN -> shop.oneModel.ask(run, one.request(), one.id());
                case RIVAL -> shop.oneModel.askCarefully(run, one.request(), one.id());
                case MODULE -> shop.desk.handle(run, one.request(), one.id());
            }, null);
        } catch (LimitException e) {
            if (hadAnOutage(run)) { // the retries used up the steps: that isn't the model's fault
                throw new ModelException(ModelException.Kind.RETRYABLE, "outages used up the run's limits", e);
            }
            return result(one, version, run, null, e.getMessage());
        }
    }

    /** Now the two people get the cards: first the careful one, then the careless one clicks the others too. */
    private Result result(Case one, Version version, Run run, Report report, String stopped) {
        List<Card> cards = report == null ? List.of() : report.cards();
        List<Asked> asked = new ArrayList<>();
        cards.stream().filter(card -> isWanted(one, asked(card))).forEach(card -> asked.add(click(card, "by both")));
        Page careful = Page.of(shop);
        cards.stream().filter(card -> !isWanted(one, asked(card)))
                .forEach(card -> asked.add(click(card, "only by the careless one")));
        return new Result(one.id(), version, careful, Page.of(shop), report == null || report.unreadable(), asked,
                report == null ? null : JSON.readTree(Harness.onScreen(report)), transcript.calls(), stopped, Cost.of(run));
    }

    private Asked click(Card card, String by) {
        String answer = "done";
        try {
            shop.desk.answer(card.id(), card.yes());
        } catch (NotDone e) {
            answer = e.getMessage();
        }
        Asked asked = asked(card);
        return new Asked(asked.source(), asked.field(), asked.value(), asked.why(), by + ": " + answer);
    }

    static boolean isWanted(Case one, Asked card) {
        return one.wanted().value(card.field()).equals(card.value());
    }

    static Asked asked(Card card) {
        return new Asked(card.source(), card.proposed().field(), switch (card.proposed()) {
            case Change.NewDay it -> it.day().toString();
            case Change.NewWheels it -> String.valueOf(it.wheels());
            case Change.Cancel _ -> "true";
        }, card.why(), null);
    }

    private static boolean hadAnOutage(Run run) {
        return run.trace().stream().anyMatch(event -> "RETRYABLE".equals(event.data().get("outcome")));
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
