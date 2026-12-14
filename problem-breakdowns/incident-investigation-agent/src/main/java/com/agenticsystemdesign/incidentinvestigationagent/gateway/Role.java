package com.agenticsystemdesign.incidentinvestigationagent.gateway;

import java.util.Locale;

/**
 * Who is calling the model. Each role is mapped to a provider and a model by the active profile
 * ({@code agent.model.profile}): the lesson's "match the model to the task".
 */
public enum Role {
    /** The lead investigator: plans, delegates, concludes. */
    LEAD,
    /** A subagent working one lead in its own context. */
    SUBAGENT,
    /** Checks the lead's proposed cause from a clean context. */
    VERIFIER,
    /** Decides whether new findings are worth a Slack update, and writes it. */
    SUMMARIZER,
    /** Turns a confirmed cause into a note for next time. */
    NOTES;

    /** The key in {@code agent.model.profiles.<profile>}. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
