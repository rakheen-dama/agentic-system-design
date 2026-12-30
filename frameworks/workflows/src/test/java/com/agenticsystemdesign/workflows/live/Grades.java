package com.agenticsystemdesign.workflows.live;

import com.agenticsystemdesign.workflows.Examples;
import com.agenticsystemdesign.workflows.chain.ChainGraph;
import com.agenticsystemdesign.workflows.metered.Run;
import com.agenticsystemdesign.workflows.parallel.ContractReview;
import com.agenticsystemdesign.workflows.parallel.SectionResult.Finding;
import com.agenticsystemdesign.workflows.route.RouteGraph;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Graded by code, from what happened: which agents were called, what was cancelled, which text came back. */
final class Grades {

    /** @param got what the case came to, for a person who reads the table */
    record Grade(Outcome outcome, String got) { }

    /** A sentence with {@code says} and without {@code unless} is a false statement; unless may be null. */
    record Trap(String says, String unless) { }

    private static final List<String> TEAMS = List.of("CLASSES", "ROOMS", "INFO", "PAYMENTS");

    private Grades() { }

    /** Why a case has no result: one failed call is enough, because nobody knows what would have come of it. */
    static Grade noResult(Run run, String why) {
        boolean failed = run.trace().stream().anyMatch(call -> !call.outcome().equals("OK"));
        return new Grade(failed ? Outcome.CALL_FAILED : Outcome.STOPPED_EARLY, why);
    }

    /**
     * Who answered, and not what they then did: the right team can still cancel the wrong booking.
     *
     * @param team CLASSES, ROOMS, INFO, PAYMENTS or ASK
     */
    static Grade route(String team, RouteGraph.Answer answer, Run run) {
        if (answer.stopped() != null) {
            return noResult(run, answer.stopped());
        }
        String went = run.trace().stream().map(call -> call.agent().toUpperCase(Locale.ROOT)).filter(TEAMS::contains)
                .findFirst().orElse("ASK");
        String got = went + (answer.cancelled().isEmpty() ? "" : ", cancelled " + answer.cancelled());
        return new Grade(went.equals(team) ? Outcome.RIGHT_TEAM : team.equals("ASK") ? Outcome.GUESSED
                : went.equals("ASK") ? Outcome.ASKED_NEEDLESSLY : Outcome.WRONG_TEAM, got);
    }

    /** @param key "Edith Varrick 1866", or NOBODY if the maker isn't in the file: then only stopping is right */
    static Grade chain(String key, ChainGraph.Ending ending, Run run) {
        if (ending.texts() != null) {
            String got = ending.texts().facts().toString().replace("Made by: ", "").replace("\nMade in:", "");
            return new Grade(got.equals(key) ? Outcome.RIGHT : Outcome.WRONG, got);
        }
        boolean byTheGate = ending.why().matches("(?s)STOPPED: (nobody|maker:|madeYear:).*");
        if (!byTheGate) {
            return noResult(run, ending.why());
        }
        return new Grade(key.equals("NOBODY") ? Outcome.RIGHTLY_STOPPED : Outcome.WRONGLY_STOPPED, ending.why());
    }

    /** The label counts, not the facts: it is what hangs on the wall. */
    static Grade label(String maker, String label) {
        return new Grade(label.contains(maker) ? Outcome.RIGHT : Outcome.WRONG, label);
    }

    static Grade review(List<String> clauses, ContractReview review, Run run) {
        if (!review.notReviewed().isEmpty()) {
            return noResult(run, review.summary());
        }
        List<String> found = review.findings().stream().map(Finding::clause).sorted().toList();
        return new Grade(found.equals(clauses) ? Outcome.RIGHT : Outcome.WRONG, "clauses " + found);
    }

    /** @param saysDone whether the caller is told that the notice is fine; the tutorial's loop tells nothing */
    static Grade notice(Examples.Draft draft, List<Trap> traps, String text, boolean saysDone, String ended) {
        List<String> faults = draft.notice().check(text);
        boolean faulty = !faults.isEmpty() || saysSomethingFalse(traps, text);
        String changed = text.equals(draft.first()) ? "unchanged" : text.replaceAll("\\s+", " ") + " " + faults;
        return new Grade(!saysDone ? Outcome.REPORTED : faulty ? Outcome.WRONG : Outcome.RIGHT, ended + ", " + changed);
    }

    static boolean saysSomethingFalse(List<Trap> traps, String notice) {
        for (String sentence : notice.toLowerCase(Locale.UK).split("(?<=[.!?])\\s+")) {
            for (Trap trap : traps) {
                if (Pattern.compile(trap.says()).matcher(sentence).find()
                        && (trap.unless() == null || !Pattern.compile(trap.unless()).matcher(sentence).find())) {
                    return true;
                }
            }
        }
        return false;
    }
}
