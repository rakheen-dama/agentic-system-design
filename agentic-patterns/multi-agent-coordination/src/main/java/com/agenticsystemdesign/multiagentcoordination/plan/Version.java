package com.agenticsystemdesign.multiagentcoordination.plan;

/** Who plans, and where it is written down. */
public enum Version {
    /** Three agents side by side; each writes to a thread-safe map. Without the fix. */
    SHARED_MAP,
    /** Three agents side by side, and the sheet checks every write. */
    TEAM,
    /** The same three, one after the other. */
    IN_TURN,
    /** One model reads the letter, and code looks for a plan; on the sheet. The rival. */
    ONE_READER,
    /** The same, on the map: when it books, its letter may be an old one. Without the fix. */
    STALE_READER
}
