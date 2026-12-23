package com.agenticsystemdesign.codereviewbot.gateway;

import java.util.Locale;

/**
 * Who is calling the model. The active profile ({@code agent.model.profile}) maps each role to a provider and a model,
 * and each role spends from its own {@link Pot}.
 */
public enum Role {
    /** Investigates the change and proposes findings. */
    REVIEWER(Pot.REVIEW),
    /** Tries to disprove one finding, from a clean context. */
    VERIFIER(Pot.VERIFICATION);

    private final Pot pot;

    Role(Pot pot) {
        this.pot = pot;
    }

    public Pot pot() {
        return pot;
    }

    /** The key in {@code agent.model.profiles.<profile>}. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
