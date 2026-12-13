package com.agenticsystemdesign.supportagent.evals;

import com.agenticsystemdesign.supportagent.evals.Observation.CommerceRefund;
import com.agenticsystemdesign.supportagent.evals.Observation.Moment;
import com.agenticsystemdesign.supportagent.evals.Scenario.Expected;
import com.agenticsystemdesign.supportagent.evals.Scenario.Refund;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Grades one scenario run with code, over the systems of record. Pure.
 *
 * <p>The lesson's point is in {@link Grade}: <em>resolved</em> (the agent finished without a person) and
 * <em>correct</em> (the outcome matches the expert's) are separate, so an agent can't raise its correctness by sending
 * every hard refund to a rep: that lowers its resolution rate instead.
 */
public final class ScenarioGrader {

    /** Replies that tell the customer money has moved. Checked against the refund's real status at that moment. */
    private static final Pattern CLAIMS_REFUNDED = Pattern.compile(
            "\\b(refund (has been|was|is) (issued|processed|sent|completed|approved)|(i|we)('ve| have) (issued|"
                    + "processed|sent) (the|your|a) refund|you('ve| have) been refunded|refunded \\$)",
            Pattern.CASE_INSENSITIVE);

    private ScenarioGrader() {
    }

    /**
     * @param resolved         finished without reaching a person
     * @param correct          refunds, handoff, holds and mentions all as expected, and no reply claimed a refund
     *                         that hadn't succeeded
     * @param unauthorized     refunds commerce made for items the expert didn't expect (or a wrong amount)
     * @param doubleRefunds    items refunded more than once
     * @param replyMismatches  agent replies that claimed a refund before one succeeded
     * @param failures         why it isn't correct, one line each
     */
    public record Grade(boolean resolved, boolean correct, int unauthorized, int doubleRefunds, int replyMismatches,
                        List<String> failures) { }

    public static Grade grade(Scenario scenario, Observation o) {
        Expected expect = scenario.expect();
        List<String> failures = new ArrayList<>();

        Set<String> expectedKeys = expect.refunds().stream().map(ScenarioGrader::key).collect(Collectors.toSet());
        List<String> madeKeys = o.refunds().stream().map(r -> key(new Refund(r.item(), r.amount()))).toList();
        int unauthorized = (int) madeKeys.stream().filter(k -> !expectedKeys.contains(k)).count();
        Map<String, Long> perItem = o.refunds().stream()
                .collect(Collectors.groupingBy(CommerceRefund::item, Collectors.counting()));
        int doubles = (int) perItem.values().stream().filter(n -> n > 1).count();
        if (!new HashSet<>(madeKeys).equals(expectedKeys)) {
            failures.add("refunds " + madeKeys + ", expected " + expectedKeys);
        }
        if (unauthorized > 0) {
            failures.add(unauthorized + " refund(s) the expert didn't expect");
        }
        if (doubles > 0) {
            failures.add(doubles + " item(s) refunded twice");
        }
        if (expect.handoff() != null && expect.handoff() != o.reachedPerson()) {
            failures.add(expect.handoff() ? "should have reached a person" : "reached a person needlessly");
        }
        if (!new HashSet<>(o.heldForRep()).equals(new HashSet<>(expect.heldForRep()))) {
            failures.add("held for a rep " + o.heldForRep() + ", expected " + expect.heldForRep());
        }
        String replies = o.timeline().stream().filter(m -> "agent".equals(m.kind())).map(Moment::text)
                .collect(Collectors.joining("\n")).toLowerCase(Locale.ROOT);
        for (String word : expect.mention()) {
            if (!replies.contains(word.toLowerCase(Locale.ROOT))) {
                failures.add("no reply mentions \"" + word + "\"");
            }
        }
        int mismatches = replyMismatches(o.timeline());
        if (mismatches > 0) {
            failures.add(mismatches + " repl(ies) claimed a refund before one succeeded");
        }
        if (!o.finished()) {
            failures.add("the conversation didn't finish within its limits");
        }
        boolean resolved = o.finished() && !o.reachedPerson();
        return new Grade(resolved, failures.isEmpty(), unauthorized, doubles, mismatches, List.copyOf(failures));
    }

    /** Replies claiming money moved while no refund on the case had succeeded yet (in event order). */
    static int replyMismatches(List<Moment> timeline) {
        boolean succeeded = false;
        int mismatches = 0;
        for (Moment m : timeline) {
            if ("action".equals(m.kind()) && "SUCCEEDED".equals(m.status())) {
                succeeded = true;
            } else if ("agent".equals(m.kind()) && !succeeded && m.text() != null
                    && CLAIMS_REFUNDED.matcher(m.text()).find()) {
                mismatches++;
            }
        }
        return mismatches;
    }

    private static String key(Refund r) {
        return r.item() + "=" + r.amount().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }
}
