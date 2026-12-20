package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.brief.Fact;
import java.util.List;

/**
 * All the critic gets. There is no field for the request, the conversation, earlier versions or earlier findings, so
 * none of them can sway it. The unconfirmed facts are left out too: those are the code checks' business, and the sight
 * of them made the 4B accuse sound sentences.
 */
public record ReviewPacket(List<Fact> facts, String draft) {

    public static ReviewPacket of(Brief brief, String draft) {
        return new ReviewPacket(brief.usableFacts(), draft);
    }

    List<Fact> factsFor(Criterion criterion) {
        return facts.stream().filter(f -> f.kind() == criterion.cites()).toList();
    }
}
