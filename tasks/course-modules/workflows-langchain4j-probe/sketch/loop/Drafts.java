package com.agenticsystemdesign.workflows.loop;

import java.util.ArrayList;
import java.util.List;

/** Every draft of one run, with what is still open on it. It isn't in the scope, so a failed step can't lose it. */
public final class Drafts {

    public record Draft(String text, List<String> open) { }

    private static final List<String> NOT_REVIEWED = List.of("Nobody has reviewed it.");

    private final List<Draft> all = new ArrayList<>();

    /** A draft without faults isn't finished: the critic still has to read it. */
    void add(String text, List<String> faults) {
        all.add(new Draft(text, faults.isEmpty() ? NOT_REVIEWED : faults));
    }

    boolean needsReview() {
        return last().open() == NOT_REVIEWED;
    }

    void reviewed(List<String> accusations) {
        all.set(all.size() - 1, new Draft(last().text(), accusations));
    }

    boolean passed() {
        return !all.isEmpty() && last().open().isEmpty();
    }

    /** The fewest open points; of two equal ones, the earlier. */
    Draft best() {
        return all.stream().reduce((a, b) -> b.open().size() < a.open().size() ? b : a).orElseThrow();
    }

    Draft last() {
        return all.getLast();
    }

    int count() {
        return all.size();
    }
}
