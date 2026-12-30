package com.agenticsystemdesign.codeexecution.sandbox;

/** How a program or a query ended. Only the first one is an answer. */
public enum Ending {
    /** It came to its end, and printed something. */
    FINISHED,
    /** An error of its own ended it. */
    FAILED,
    /** We ended it, or it ended without a last message. */
    STOPPED,
    /** The model's reply held nothing that could run. */
    NOTHING_WRITTEN,
    /** There was no sandbox, so nothing ran. Nothing runs outside one instead. */
    NO_SANDBOX
}
