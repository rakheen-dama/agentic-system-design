package com.agenticsystemdesign.resourceawareoptimization.queue;

import com.agenticsystemdesign.resourceawareoptimization.read.Tier;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The tiers this app was started with. */
public final class Tiers {

    private final Map<Tier.Id, Tier> tiers;

    public Tiers(List<Tier> tiers) {
        this.tiers = tiers.stream().collect(Collectors.toUnmodifiableMap(Tier::id, Function.identity()));
    }

    /** @throws IllegalArgumentException when the policy needs a tier that is switched off */
    public List<Tier> of(Policy policy) {
        return policy.tiers().stream().map(id -> {
            Tier tier = tiers.get(id);
            if (tier == null) {
                throw new IllegalArgumentException(
                        policy + " needs the " + id + " tier, which is off; start the app with " + id + "_TIER=true");
            }
            return tier;
        }).toList();
    }
}
