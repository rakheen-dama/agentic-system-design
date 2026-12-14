package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;

/**
 * Decides when an author's context is compacted and how far. Guarantee: nothing is lost, only moved out of view. A
 * masked tool result stays in its evidence row ({@code get_evidence} reloads it), and the state record that replaces
 * the masked turns is built from typed findings ({@link Findings#stateRecord()}), not from a summary the model wrote.
 *
 * <p>Hysteresis: compaction starts only when the view passes {@code compactAt}, and then masks the oldest results
 * until the view is under {@code compactTo}. The calls after it fit without compacting again, so their prefix stays
 * the same and stays cached (context-engineering showed a threshold with no gap compacting on every turn).
 */
public final class Compactor {

    /** A new marker: mask tool results up to {@code maskThrough}; {@code before}/{@code after} in tokens. */
    public record Compaction(int maskThrough, String stateRecord, int before, int after) { }

    private final int compactAt;
    private final int compactTo;

    public Compactor(int compactAt, int compactTo) {
        if (compactTo >= compactAt) {
            throw new IllegalArgumentException("compact-to must be below compact-at (hysteresis)");
        }
        this.compactAt = compactAt;
        this.compactTo = compactTo;
    }

    /**
     * @param estimate tokens of a rendered view (the gateway's estimate, tool definitions included)
     * @return the marker to append, or empty when the current view fits (or nothing is left to mask)
     */
    public Optional<Compaction> compact(String systemPrompt, List<Turn> turns, Map<Integer, String> headlines,
                                        String stateRecord, ToIntFunction<List<Message>> estimate) {
        int before = estimate.applyAsInt(ContextAssembler.render(systemPrompt, turns, headlines));
        if (before <= compactAt) {
            return Optional.empty();
        }
        Turn current = ContextAssembler.latestMarker(turns);
        List<Turn> candidates = turns.stream()
                .filter(t -> t.kind() == Message.Kind.TOOL && !t.evidence().isEmpty())
                .filter(t -> current == null || !ContextAssembler.masks(current, t))
                .toList();
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        int nextSeq = turns.getLast().seq() + 1;
        Compaction last = null;
        for (Turn oldest : candidates) {
            List<Turn> view = new ArrayList<>(turns);
            view.add(new Turn(nextSeq, Message.Kind.USER, null, stateRecord, null, null, null, null, oldest.seq()));
            int after = estimate.applyAsInt(ContextAssembler.render(systemPrompt, view, headlines));
            last = new Compaction(oldest.seq(), stateRecord, before, after);
            if (after <= compactTo) {
                break;
            }
        }
        return Optional.of(last);
    }
}
