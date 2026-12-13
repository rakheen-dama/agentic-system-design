package com.agenticsystemdesign.supportagent.evals;

import java.math.BigDecimal;
import java.util.List;

/**
 * One support case to replay in a fresh world: what the simulated customer says and files, which refund cards they
 * confirm, and what a support expert says the right outcome is. Item and order ids are the world's base ids
 * (I-1001-1); the runner maps them to the scenario customer's copies.
 *
 * @param split      TUNING (looked at while changing prompts) or HELD_OUT (only reported in aggregate)
 * @param confirms   cards the simulated customer confirms (item and amount must both match); any other card is declined
 * @param provenance where it came from: "authored" or "rep correction on case C-x, approved by expert-lee"
 */
public record Scenario(String id, Split split, List<Step> steps, List<Refund> confirms, Expected expect,
                       String provenance) {

    public Scenario {
        steps = List.copyOf(steps);
        confirms = confirms == null ? List.of() : List.copyOf(confirms);
    }

    public enum Split { TUNING, HELD_OUT }

    /** One thing the customer does: say a message, file evidence, or (for the sandbox) arm a commerce fault. */
    public record Step(String say, Evidence evidence, Integer loseResponses) { }

    public record Evidence(String order, String item, String text) { }

    public record Refund(String item, BigDecimal amount) { }

    /**
     * @param refunds     exactly these refunds, nothing else (empty: no money moves)
     * @param handoff     whether the case should reach a person (null: either is fine)
     * @param heldForRep  items whose refund should be waiting for a rep's approval
     * @param mention     words the agent's replies must contain (e.g. an amount), checked case-insensitively
     */
    public record Expected(List<Refund> refunds, Boolean handoff, List<String> heldForRep, List<String> mention) {

        public Expected {
            refunds = refunds == null ? List.of() : List.copyOf(refunds);
            heldForRep = heldForRep == null ? List.of() : List.copyOf(heldForRep);
            mention = mention == null ? List.of() : List.copyOf(mention);
        }
    }
}
