package com.agenticsystemdesign.dataanalystagent.gate;

/** The logins that the comparisons run under. */
public enum Comparison {
    /** {@code desk_all}, on what the tills write. */
    RAW_TABLES,
    /** {@code desk_all}, on the clean tables. */
    CLEAN_TABLES,
    /** {@code desk_shared}: one login for everybody, with a setting that says who is asking. Here: Coast. */
    SHARED_LOGIN,
    /** {@code desk_coast}. */
    OWN_LOGIN
}
