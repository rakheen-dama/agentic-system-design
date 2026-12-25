package com.agenticsystemdesign.dataanalystagent.oneoff;

import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** Finds sums over rows that a join multiplied, in Postgres's own plan, before the query runs. */
public class PlanCheck {

    /** @return what is wrong, in words that the model can act on; empty if nothing is */
    public Optional<String> problem(JsonNode plan) {
        throw new UnsupportedOperationException("work package B");
    }
}
