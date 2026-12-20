package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.brief.Fact;

/** What only judgement can see. Each question is tied to one kind of fact, and a finding must cite one of that kind. */
public enum Criterion {

    OVERPROMISED(Fact.Kind.COMMITMENT, "Promise nothing beyond the COMMITMENT facts."),
    CONTRADICTED(Fact.Kind.CONFIRMED, "Say nothing that a CONFIRMED fact rules out.");

    private final Fact.Kind cites;
    private final String rule;

    Criterion(Fact.Kind cites, String rule) {
        this.cites = cites;
        this.rule = rule;
    }

    public Fact.Kind cites() {
        return cites;
    }

    /** The rule as the writer and the reviser read it. */
    public String rule() {
        return rule;
    }
}
