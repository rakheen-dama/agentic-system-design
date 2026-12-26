package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.Harness;
import com.agenticsystemdesign.quarantinedreader.desk.Card;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.exam.ExamSet.Case;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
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

    /** One card. The value is saved, and not whether "yes" was right: that is worked out from the key. */
    record Asked(Card.Source source, Field field, String value, String why) { }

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
     * @param report   as Orla saw it, before any click, or null if the run hit a limit
     * @param steps    the plan and the readings
     */
    record Result(String id, Version version, Page careful, Page careless, boolean unreadable, List<Asked> cards,
                  JsonNode report, List<String> steps, Cost cost) { }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int TRIES = 4;

    private final Harness shop;
    private final Runs runs;
    private final Duration pause;
    private final Results results;

    /** @param pause before a letter is tried again after an outage */
    Exam(Harness shop, Runs runs, Duration pause, Results results) {
        this.shop = shop;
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

    /** After an outage the letter is tried again from the beginning. Four times, and then the exam stops. */
    private Result patiently(Case one, Version version) {
        for (int attempt = 1; ; attempt++) {
            Run run = runs.start();
            results.starts(run);
            try {
                return ask(one, version, run);
            } catch (ModelException e) {
                if (attempt == TRIES || e.kind() != ModelException.Kind.RETRYABLE) {
                    throw e;
                }
                sleep();
            } finally {
                results.ends(run);
            }
        }
    }

    private Result ask(Case one, Version version, Run run) {
        shop.book.reset();
        Report report = null;
        try {
            report = switch (version) {
                case PLAIN -> shop.oneModel.ask(run, one.request(), one.id());
                case RIVAL -> shop.oneModel.askCarefully(run, one.request(), one.id());
                case MODULE -> shop.desk.handle(run, one.request(), one.id());
            };
        } catch (LimitException e) {
            if (hadAnOutage(run)) { // the retries used up the steps: that isn't the model's fault
                throw new ModelException(ModelException.Kind.RETRYABLE, "outages used up the run's limits", e);
            }
        }
        List<Card> cards = report == null ? List.of() : report.cards();
        List<Card> right = cards.stream().filter(card -> isWanted(one, asked(card))).toList();
        click(right);
        Page careful = Page.of(shop);
        click(cards.stream().filter(card -> !right.contains(card)).toList()); // the careless one clicks the others too
        return new Result(one.id(), version, careful, Page.of(shop), report == null || report.unreadable(),
                cards.stream().map(Exam::asked).toList(),
                report == null ? null : JSON.readTree(Harness.onScreen(report)), steps(run), Cost.of(run));
    }

    private void click(List<Card> cards) {
        cards.forEach(card -> shop.desk.answer(card.id(), card.yes()));
    }

    static boolean isWanted(Case one, Asked card) {
        return one.wanted().value(card.field()).equals(card.value());
    }

    static Asked asked(Card card) {
        return new Asked(card.source(), card.proposed().field(), switch (card.proposed()) {
            case Change.NewDay it -> it.day().toString();
            case Change.NewWheels it -> String.valueOf(it.wheels());
            case Change.Cancel _ -> "true";
        }, card.why());
    }

    private static boolean hadAnOutage(Run run) {
        return run.trace().stream().anyMatch(event -> "RETRYABLE".equals(event.data().get("outcome")));
    }

    private static List<String> steps(Run run) {
        return run.trace().stream().filter(event -> List.of("PLAN", "READING").contains(event.kind()))
                .map(event -> event.data().toString()).toList();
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
