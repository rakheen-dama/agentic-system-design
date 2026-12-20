package com.agenticsystemdesign.planning.desk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * The open jobs, and whose turn it is: the label's points plus a point for every tick a job has waited. A label is
 * worth at most 10 points, so a job that has waited longer than that is ahead of everything that arrives or is served
 * later.
 */
public final class Backlog {

    /** @param points the label's points plus {@code waited} times the weight of a tick */
    public record Score(String job, int label, int waited, int points) { }

    /** @param scores every open job's score at this tick, the chosen one included */
    public record Pick(Job job, List<Score> scores) { }

    private static final class Entry {
        private final Job job;
        private int waitsSince;

        private Entry(Job job, int waitsSince) {
            this.job = job;
            this.waitsSince = waitsSince;
        }
    }

    private final int agePerTick;
    private final List<Entry> entries = new ArrayList<>(); // in order of arrival

    /** @param agePerTick points per tick waited; with 0, a quiet job waits as long as pressing ones keep coming */
    public Backlog(int agePerTick) {
        this.agePerTick = agePerTick;
    }

    /** @param tick the first tick that could serve the job */
    public void add(Job job, int tick) {
        entries.add(new Entry(job, tick));
    }

    /** The open job with the most points, the one that came first if they are equal. Its wait starts again. */
    public Optional<Pick> pick(int tick) {
        entries.removeIf(entry -> !entry.job.isOpen());
        List<Score> scores = entries.stream().map(entry -> score(entry, tick)).toList();
        return entries.stream().max( // of two equals, the first one
                        Comparator.comparingInt(entry -> score(entry, tick).points()))
                .map(entry -> {
                    entry.waitsSince = tick + 1;
                    return new Pick(entry.job, scores);
                });
    }

    private Score score(Entry entry, int tick) {
        int label = entry.job.labels().score();
        int waited = tick - entry.waitsSince;
        return new Score(entry.job.id(), label, waited, label + agePerTick * waited);
    }
}
