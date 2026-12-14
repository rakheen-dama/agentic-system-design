package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import java.util.List;

/**
 * What a tool call gave back to the model, and the evidence it saved.
 *
 * @param content      the tool result the model sees (shaped, capped, untrusted text wrapped)
 * @param evidenceSeqs evidence written by this call (empty for a refused or invalid call)
 */
public record ToolOutcome(String callId, String tool, Status status, String content, List<Integer> evidenceSeqs) {

    public enum Status {
        OK,
        /** Not a tool this author may call (deny by default). */
        REFUSED,
        /** The arguments didn't parse or validate: the model can fix them (counts toward the repair limit). */
        INVALID,
        /** The source system didn't answer: a finding in itself, never an empty result. */
        UNAVAILABLE,
        ERROR
    }

    public ToolOutcome {
        evidenceSeqs = evidenceSeqs == null ? List.of() : List.copyOf(evidenceSeqs);
    }

    /** A result that saved no evidence. */
    public static ToolOutcome of(ToolCall call, Status status, String content) {
        return new ToolOutcome(call.id(), call.name(), status, content, List.of());
    }
}
