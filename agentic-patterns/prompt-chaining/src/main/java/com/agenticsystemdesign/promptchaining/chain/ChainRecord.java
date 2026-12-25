package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.check.CheckedText;
import com.agenticsystemdesign.promptchaining.check.Outcome;
import com.agenticsystemdesign.promptchaining.check.Outcome.Passed;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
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
    private Pass pass = new Pass(null);

    public ChainRecord(String id, Exhibit exhibit) {
        this.id = id;
        this.exhibit = exhibit;
    }

    ReentrantLock passLock() {
        return passLock;
    }

    /** The replies that passed stay. The pass before is forgotten, its texts included. */
    synchronized void startPass(String runId, List<String> correctedNotes) {
        if (correctedNotes != null) {
            exhibit = exhibit.withNotes(correctedNotes);
        }
        pass = new Pass(runId);
    }

    synchronized Exhibit exhibit() {
        return exhibit;
    }

    synchronized void begin(String step) {
        pass.begin(step);
    }

    /** The reply that passed this step before, if the request is the same to the letter: same notes, same facts. */
    synchronized Optional<String> keptReply(String step, ModelRequest request) {
        return Optional.ofNullable(keptReplies.get(step)).filter(kept -> kept.request().equals(request))
                .map(Kept::reply);
    }

    synchronized void reused(String step) {
        pass.reused(step, keptReplies.get(step).repaired());
    }

    synchronized void attempt(String step, ModelRequest request, String reply, Outcome<?> outcome) {
        boolean repaired = pass.attempt(step, reply, outcome);
        if (outcome instanceof Passed<?>) {
            keptReplies.put(step, new Kept(request, reply, repaired));
        }
    }

    synchronized void done(CheckedText... texts) {
        pass.done(texts);
    }

    synchronized void stopped(List<String> reasons) {
        pass.stopped(reasons);
    }

    /** However a pass ends, it doesn't stay RUNNING. */
    synchronized void endPass() {
        if (pass.isRunning()) {
            pass.stopped(List.of("an unexpected error ended this pass; the application's log says which"));
        }
    }

    public synchronized ChainReport report() {
        return pass.report(id, exhibit);
    }
}
