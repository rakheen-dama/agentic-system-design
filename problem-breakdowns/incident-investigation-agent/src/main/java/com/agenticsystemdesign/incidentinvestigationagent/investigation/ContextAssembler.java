package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds what one model call sees from an author's saved turns. The order never changes: the system prompt (and the
 * tool definitions, sent beside it), then the opening turn (the head start, an assignment, a proposal to check),
 * then the transcript. The prefix is never edited, so a provider can reuse its cache across calls.
 *
 * <p>Compaction is a view, never an edit: the latest marker turn masks the tool results up to its seq, each replaced
 * by a pointer to its evidence, and is rendered where it was saved as the state record. Older markers are dropped.
 * Between two compactions the view only grows at the end (hysteresis keeps it that way).
 */
public final class ContextAssembler {

    private ContextAssembler() { }

    public static List<Message> render(String systemPrompt, List<Turn> turns, Map<Integer, String> headlines) {
        Turn marker = latestMarker(turns);
        List<Message> messages = new ArrayList<>();
        messages.add(Message.system(systemPrompt));
        for (Turn t : turns) {
            if (t.isMarker()) {
                if (t == marker) {
                    messages.add(Message.user(t.content()));
                }
            } else if (marker != null && masks(marker, t)) {
                messages.add(Message.toolResult(t.toolCallId(), t.toolName(), masked(t, headlines)));
            } else {
                messages.add(t.message());
            }
        }
        return messages;
    }

    /** Whether {@code marker} hides this turn's content: a tool result with evidence, at or before its mask line. */
    static boolean masks(Turn marker, Turn t) {
        return t.kind() == Message.Kind.TOOL && !t.evidence().isEmpty() && t.seq() <= marker.maskThrough();
    }

    static Turn latestMarker(List<Turn> turns) {
        Turn latest = null;
        for (Turn t : turns) {
            if (t.isMarker()) {
                latest = t;
            }
        }
        return latest;
    }

    /** {@code [ev-12 masked: <headline>; get_evidence("ev-12") to reload]} for each piece of evidence. */
    static String masked(Turn t, Map<Integer, String> headlines) {
        return t.evidence().stream()
                .map(seq -> "[ev-%d masked: %s; get_evidence(\"ev-%d\") to reload]"
                        .formatted(seq, headlines.getOrDefault(seq, t.toolName() + " result"), seq))
                .collect(Collectors.joining("\n"));
    }
}
