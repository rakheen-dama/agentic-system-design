package com.agenticsystemdesign.goalmonitoring.monitor;

import com.agenticsystemdesign.goalmonitoring.goal.Gap;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import java.util.ArrayList;
import java.util.List;

/**
 * One measurement per turn, and the start as entry 0. Only measurements go in: there is no place for what the agent
 * says about its progress. Since each one holds the rota it was taken of, the best rota so far is never lost.
 */
public final class ProgressLedger {

    private final List<Measurement> entries = new ArrayList<>();

    public ProgressLedger(Measurement start) {
        entries.add(start);
    }

    public void add(Measurement afterTurn) {
        entries.add(afterTurn);
    }

    /** After a turn was undone: the turn still counts, with the rota that was put back. */
    public void replaceLast(Measurement restored) {
        entries.set(turns(), restored);
    }

    public int turns() {
        return entries.size() - 1;
    }

    public Measurement last() {
        return entries.getLast();
    }

    /** The fewest gaps with every promise kept; the earliest such rota, so that a tie is no progress. */
    public Measurement best() {
        return entries.get(bestTurn());
    }

    /** Turns since the last new best. A rise on the way to something better costs turns, and nothing else. */
    public int turnsSinceBest() {
        return turns() - bestTurn();
    }

    private int bestTurn() {
        int best = 0; // the start keeps every promise: the contract refuses any other
        for (int turn = 1; turn <= turns(); turn++) {
            Measurement entry = entries.get(turn);
            if (entry.brokenPromises().isEmpty() && entry.gaps().size() < entries.get(best).gaps().size()) {
                best = turn;
            }
        }
        return best;
    }

    /** The gaps that the last turn closed. */
    public List<Gap> closed() {
        return onlyIn(entries.get(turns() - 1), last());
    }

    /** The gaps that the last turn opened. */
    public List<Gap> opened() {
        return onlyIn(last(), entries.get(turns() - 1));
    }

    private static List<Gap> onlyIn(Measurement one, Measurement other) {
        return one.gaps().stream().filter(gap -> !other.gaps().contains(gap)).toList();
    }
}
