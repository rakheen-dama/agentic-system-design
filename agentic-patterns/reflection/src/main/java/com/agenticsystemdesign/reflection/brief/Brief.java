package com.agenticsystemdesign.reflection.brief;

import com.agenticsystemdesign.reflection.brief.Fact.Kind;
import java.util.List;

/**
 * What a notice is written from.
 *
 * @param request what the duty manager asked for, wishes included; only the writer ever sees it
 * @param facts   what is true, and what is only suspected
 */
public record Brief(String id, String request, List<Fact> facts) {

    public Brief {
        facts = List.copyOf(facts);
        for (Kind kind : Kind.values()) { // the critic's schema lists the facts of a kind, and an empty list isn't one
            if (facts.stream().noneMatch(f -> f.kind() == kind)) {
                throw new IllegalArgumentException("brief " + id + " has no " + kind + " fact");
            }
        }
    }

    /** The facts a notice may build on. */
    public List<Fact> usableFacts() {
        return facts.stream().filter(f -> f.kind() != Kind.UNCONFIRMED).toList();
    }

    public Fact fact(String factId) {
        return facts.stream().filter(f -> f.id().equals(factId)).findFirst().orElseThrow();
    }
}
