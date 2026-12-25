package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.chain.ChainReport.Attempt;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Status;
import com.agenticsystemdesign.promptchaining.chain.ChainReport.Step;
import com.agenticsystemdesign.promptchaining.check.CheckedText;
import com.agenticsystemdesign.promptchaining.check.Outcome;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.check.TextKind;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * What one chain remembers: its notes, the replies that passed, and its latest pass. In memory; in production, a table.
 *
 * <p>It holds replies as plain text, never a checked value: a reply that is used again goes through its gate again.
 */
public final class ChainRecord {

    /** A reply that passed, with the exact request it answered. */
    private record Kept(ModelRequest request, String reply, boolean repaired) { }

    private final String id;
    /** Held for a whole pass. The synchronized methods below take a moment each, so a report can be read meanwhile. */
    private final ReentrantLock passLock = new ReentrantLock();
    private final Map<String, Kept> keptReplies = new HashMap<>();
    private Exhibit exhibit;

    // The latest pass.
    private String runId;
    private Status status = Status.RUNNING;
    private List<String> problems = List.of();
    private final List<Step> steps = new ArrayList<>();
    private final Map<TextKind, String> texts = new EnumMap<>(TextKind.class);

    public ChainRecord(String id, Exhibit exhibit) {
        this.id = id;
        this.exhibit = exhibit;
    }

    ReentrantLock passLock() {
        return passLock;
    }

    /** Forgets the pass before this one, its texts included, but not the replies that passed. */
    public synchronized void startPass(String runId, List<String> correctedNotes) {
        if (correctedNotes != null) {
            exhibit = exhibit.withNotes(correctedNotes);
        }
        this.runId = runId;
        status = Status.RUNNING;
        problems = List.of();
        steps.clear();
        texts.clear();
    }

    synchronized Exhibit exhibit() {
        return exhibit;
    }

    synchronized void begin(String step) {
        steps.add(new Step(step, false, false, List.of()));
    }

    /** The reply that passed this step before, if the request is the same to the letter: same notes, same facts. */
    synchronized Optional<String> keptReply(String step, ModelRequest request) {
        return Optional.ofNullable(keptReplies.get(step)).filter(kept -> kept.request().equals(request))
                .map(Kept::reply);
    }

    synchronized void reused(String step) {
        steps.removeLast();
        steps.add(new Step(step, true, keptReplies.get(step).repaired(), List.of()));
    }

    synchronized void attempt(String step, ModelRequest request, String reply, Outcome<?> outcome) {
        List<Attempt> attempts = new ArrayList<>(steps.removeLast().attempts());
        attempts.add(new Attempt(reply, outcome.reasons()));
        boolean passed = outcome instanceof Passed<?>;
        boolean repaired = passed && attempts.size() > 1;
        steps.add(new Step(step, false, repaired, List.copyOf(attempts)));
        if (passed) {
            keptReplies.put(step, new Kept(request, reply, repaired));
        }
    }

    synchronized void done(CheckedText... checked) {
        for (CheckedText text : checked) {
            texts.put(text.kind(), text.text());
        }
        status = Status.DONE;
    }

    synchronized void stopped(List<String> reasons) {
        problems = reasons;
        status = Status.STOPPED;
    }

    /** However a pass ends, it doesn't stay RUNNING. */
    synchronized void endPass() {
        if (status == Status.RUNNING) {
            stopped(List.of("an unexpected error ended this pass; the application's log says which"));
        }
    }

    public synchronized ChainReport report() {
        String stoppedAt = status == Status.STOPPED && !steps.isEmpty() ? steps.getLast().name() : null;
        return new ChainReport(id, runId, exhibit.id(), exhibit.notes(), status, stoppedAt, problems,
                List.copyOf(steps), new EnumMap<>(texts));
    }
}
