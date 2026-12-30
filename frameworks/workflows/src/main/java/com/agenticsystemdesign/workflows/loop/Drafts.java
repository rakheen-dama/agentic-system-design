package com.agenticsystemdesign.workflows.loop;

import java.util.ArrayList;
import java.util.List;

/** Every draft of one run, with what is open on it. It isn't in the scope, so a failed step can't lose it. */
final class Drafts {

    /** @param read whether the critic has read it */
    record Draft(String text, List<String> open, boolean read) {

        /** Nobody knows about an unread draft, so both of the critic's rules count as open. */
        int points() {
            return open.size() + (read ? 0 : 2);
        }
    }

    private final List<Draft> all = new ArrayList<>();

    void add(String text, List<String> faults) {
        all.add(new Draft(text, faults, false));
    }

    /** Code found nothing in it. That isn't enough. */
    boolean needsReview() {
        return !last().read() && last().open().isEmpty();
    }

    void reviewed(List<String> accusations) {
        all.set(all.size() - 1, new Draft(last().text(), accusations, true));
    }

    boolean passed() {
        return !all.isEmpty() && last().read() && last().open().isEmpty();
    }

    /** The fewest open points; of two equal ones, the earlier. */
    Draft best() {
        return all.stream().reduce((a, b) -> b.points() < a.points() ? b : a).orElseThrow();
    }

    Draft last() {
        return all.getLast();
    }

    int count() {
        return all.size();
    }
}
