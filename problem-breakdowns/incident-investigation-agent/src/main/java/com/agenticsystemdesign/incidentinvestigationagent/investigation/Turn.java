package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.Message;
import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;
import java.util.List;

/**
 * One saved message of one author's conversation ({@code turns}): append-only, so what the model was shown can always
 * be read back. A compaction is a turn too (a <em>marker</em>): it says which tool results the view masks from now on
 * and carries the state record that stands in for them.
 *
 * @param key         what saved it (e.g. {@code lead/step-3}): a retried activity finds its own turns by key
 * @param evidence    on a TOOL turn: the evidence the call wrote (what a mask points to)
 * @param maskThrough on a marker: tool results up to this seq are masked; null on every other turn
 * @param replay      on an ASSISTANT turn: Claude's own form of it ({@link Message.Replay}), or null
 */
public record Turn(int seq, Message.Kind kind, String key, String content, List<ToolCall> toolCalls,
                   String toolCallId, String toolName, List<Integer> evidence, Integer maskThrough, Message.Replay replay) {

    public Turn(int seq, Message.Kind kind, String key, String content, List<ToolCall> toolCalls, String toolCallId,
                String toolName, List<Integer> evidence, Integer maskThrough) {
        this(seq, kind, key, content, toolCalls, toolCallId, toolName, evidence, maskThrough, null);
    }

    public Turn {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
    }

    public boolean isMarker() {
        return maskThrough != null;
    }

    /** The turn as the model sees it, unmasked. */
    public Message message() {
        return new Message(kind, content, toolCalls, toolCallId, toolName, replay);
    }
}
