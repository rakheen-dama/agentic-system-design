package com.agenticsystemdesign.personalassistant.conversation;

import java.util.Arrays;

/** What a client sees in the conversation's event log (the SSE {@code event:} name is the wire name). */
public enum EventType {
    USER_MESSAGE("user_message"),
    ASSISTANT_MESSAGE("assistant_message"),
    /** The router couldn't tell which task a message is about: the question, and the tasks it may be about. */
    CLARIFY("clarify"),
    /** A short line the harness writes while a task works ("Checking your calendar"), never a raw tool call. */
    PROGRESS("progress"),
    /** A card to approve: carries only the action id; the client reads the card from the broker. */
    APPROVAL_REQUESTED("approval_requested"),
    APPROVAL_DECIDED("approval_decided"),
    ACTION_RESULT("action_result"),
    TASK_STATUS("task_status");

    private final String wire;

    EventType(String wire) {
        this.wire = wire;
    }

    public String wire() {
        return wire;
    }

    public static EventType ofWire(String wire) {
        return Arrays.stream(values()).filter(t -> t.wire.equals(wire)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown event type " + wire));
    }
}
