package com.agenticsystemdesign.resourceawareoptimization.queue;

import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import com.agenticsystemdesign.resourceawareoptimization.read.Tier.Id;
import java.util.List;
import java.util.stream.Collectors;

/** How a queue's budget is spent: a list of tiers, cheapest first. Policies differ in nothing else. */
public enum Policy {
    FAST_ONLY(Id.FAST),
    THINK_ALWAYS(Id.THINK),
    /** The pattern: everything at the cheapest tier, and a better one only for what fails the check. */
    CASCADE(Id.FAST, Id.THINK),
    /** The same, with the second readings bought from Claude instead of from the laptop's GPU. */
    CASCADE_HAIKU(Id.FAST, Id.HAIKU);

    private final List<Tier.Id> tiers;

    Policy(Tier.Id... tiers) {
        this.tiers = List.of(tiers);
    }

    public List<Tier.Id> tiers() {
        return tiers;
    }

    /** Which dollars the queue's budget counts. */
    public String dollars() {
        return tiers.stream().map(Tier.Id::dollars).distinct().collect(Collectors.joining(" + "));
    }
}
