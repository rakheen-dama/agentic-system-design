package com.agenticsystemdesign.personalassistant.conversation;

import java.util.Locale;

/** What a client sees in the conversation's event log (the SSE {@code event:} name is the wire name). */
public enum EventType {
    USER_MESSAGE,
    ASSISTANT_MESSAGE,
    /** The router couldn't tell which task a message is about: the question, and the tasks it may be about. */
    CLARIFY,
    /** A short line the harness writes while a task works ("Checking your calendar"), never a raw tool call. */
    PROGRESS,
    /** A card to approve: carries only the action id; the client reads the card from the broker. */
    APPROVAL_REQUESTED,
    APPROVAL_DECIDED,
    ACTION_RESULT,
    TASK_STATUS;

    /** The name in lower case: {@code user_message}. */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static EventType ofWire(String wire) {
        return valueOf(wire.toUpperCase(Locale.ROOT));
    }
}
