package com.agenticsystemdesign.routing.report;

import com.agenticsystemdesign.routing.route.Route;
import com.agenticsystemdesign.routing.route.RouteDecision;
import com.agenticsystemdesign.routing.route.RouteDecision.By;
import com.agenticsystemdesign.routing.route.RouteDecision.Clarify;
import com.agenticsystemdesign.routing.route.RouteDecision.Dispatch;
import com.agenticsystemdesign.routing.route.RouteRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Predicate;
import java.util.stream.LongStream;
import java.util.stream.Stream;

/**
 * How well messages were routed. One accuracy figure would hide what matters: a guess (dispatched, though nobody could
 * know) can cancel the wrong booking, while a needless question only costs the member a moment. So every message is
 * counted under exactly one of six outcomes, as a count: a few dozen messages don't carry percentages.
 *
 * <p>Which routes a question offers isn't graded, only that there was one.
 *
 * @param matrix            expected label -> what happened -> how many
 * @param routedRight       had one right route, and went there
 * @param askedRight        had none or several, and the router noticed
 * @param guessed           had none or several, and was dispatched all the same
 * @param askedNeedlessly   had one right route, and the router saw none or several
 * @param wrongRoute        had one right route, and went to another
 * @param noAnswer          the router was down or its answer unusable: the member is asked, but nobody noticed anything
 * @param guessedIntoAWrite the guesses that went to a route that can change something
 * @param byRule            decided without a model
 * @param medianRouterMs    over the messages a model routed; -1 when there are none
 */
public record RoutingReport(Map<String, Map<String, Integer>> matrix, int messages, int routedRight, int askedRight,
                            int guessed, int askedNeedlessly, int wrongRoute, int noAnswer, int guessedIntoAWrite,
                            int byRule, long medianRouterMs, double costUsd, List<Miss> misses) {

    static final String ASKED = "ASKED";
    static final String NO_ANSWER = "NO_ANSWER";

    /** One routed message. {@code routerMs} is empty when no model was asked. */
    public record Outcome(RoutingCase labelled, RouteDecision decision, OptionalLong routerMs, double costUsd) {

        String got() {
            return switch (decision) {
                case Dispatch to -> to.route().id();
                case Clarify ask -> switch (ask.why()) {
                    case SEVERAL_FIT, NONE_FITS -> ASKED;
                    case UNUSABLE_ANSWER, NO_ANSWER -> NO_ANSWER;
                };
            };
        }

        boolean right() {
            return got().equals(labelled.shouldAsk() ? ASKED : labelled.expected());
        }
    }

    public record Miss(String message, String expected, String got) { }

    public static RoutingReport of(RouteRegistry registry, List<Outcome> outcomes) {
        Predicate<Outcome> clear = o -> !o.labelled().shouldAsk();
        Predicate<Outcome> dispatched = o -> o.decision() instanceof Dispatch;
        Predicate<Outcome> guessed = dispatched.and(clear.negate());
        return new RoutingReport(matrix(registry, outcomes), outcomes.size(),
                count(outcomes, clear.and(Outcome::right)),
                count(outcomes, clear.negate().and(Outcome::right)),
                count(outcomes, guessed),
                count(outcomes, clear.and(o -> o.got().equals(ASKED))),
                count(outcomes, clear.and(dispatched).and(o -> !o.right())),
                count(outcomes, o -> o.got().equals(NO_ANSWER)),
                count(outcomes, guessed.and(o -> ((Dispatch) o.decision()).route().canWrite())),
                count(outcomes, o -> o.decision() instanceof Dispatch to && to.by() == By.RULE),
                median(outcomes.stream().flatMapToLong(o -> o.routerMs().stream())),
                outcomes.stream().mapToDouble(Outcome::costUsd).sum(),
                outcomes.stream().filter(o -> !o.right())
                        .map(o -> new Miss(o.labelled().message(), o.labelled().expected(), o.got())).toList());
    }

    private static Map<String, Map<String, Integer>> matrix(RouteRegistry registry, List<Outcome> outcomes) {
        List<String> routes = registry.all().stream().map(Route::id).toList();
        Map<String, Map<String, Integer>> matrix = new LinkedHashMap<>();
        for (String expected : with(routes, RoutingCase.SEVERAL_FIT, RoutingCase.NONE_FITS)) {
            Map<String, Integer> row = new LinkedHashMap<>();
            with(routes, ASKED, NO_ANSWER).forEach(got -> row.put(got,
                    count(outcomes, o -> o.labelled().expected().equals(expected) && o.got().equals(got))));
            matrix.put(expected, row);
        }
        return matrix;
    }

    private static List<String> with(List<String> routes, String... more) {
        return Stream.concat(routes.stream(), Stream.of(more)).toList();
    }

    private static int count(List<Outcome> outcomes, Predicate<Outcome> which) {
        return (int) outcomes.stream().filter(which).count();
    }

    private static long median(LongStream values) {
        long[] sorted = values.sorted().toArray();
        return sorted.length == 0 ? -1 : sorted[sorted.length / 2];
    }
}
