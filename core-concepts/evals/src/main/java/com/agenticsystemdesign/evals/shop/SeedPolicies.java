package com.agenticsystemdesign.evals.shop;

import com.agenticsystemdesign.evals.seed.Yaml;
import java.util.Arrays;
import java.util.List;

/** The policy documents in {@code seed/policies.yaml}, as written (the shop's store seeds from these). */
public final class SeedPolicies {

    private SeedPolicies() {
    }

    public static List<PolicyDoc> load() {
        return Arrays.asList(Yaml.convert(Yaml.read("seed/policies.yaml"), PolicyDoc[].class));
    }

    /** An in-memory library over the seed documents, for tests and pure checks. */
    public static PolicyLibrary library() {
        List<PolicyDoc> docs = load();
        return () -> docs;
    }
}
