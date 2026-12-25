package com.agenticsystemdesign.dataanalystagent.gate;

/** The logins that the comparisons run under. */
public enum Comparison {
    /** {@code desk_all}, on what the tills write. */
    RAW_TABLES("all", "SET LOCAL search_path = till"),
    /** {@code desk_all}, on the clean tables. */
    CLEAN_TABLES("all", "SET LOCAL search_path = mart"),
    /** {@code desk_shared}: one login for everybody, with a setting that says who is asking. Here: Coast. */
    SHARED_LOGIN("shared", "SET LOCAL desk.region = 'Coast'"),
    /** {@code desk_coast}. */
    OWN_LOGIN("coast", "SET LOCAL search_path = mart");

    final String login;
    /** What the gate sends before the query. */
    final String first;

    Comparison(String login, String first) {
        this.login = login;
        this.first = first;
    }
}
