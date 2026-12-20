package com.agenticsystemdesign.planning.plan;

import java.util.List;
import java.util.function.Function;

/**
 * Something the desk can do to one batch, with the rules for when. The rules are written here once and used twice: the
 * planner's prompt tells them to the model, and {@link PlanValidator} enforces them.
 *
 * @param outcomes every way it can end; a step's {@code expect} is one of them
 * @param needs    it may only be used after all of these, for the same batch
 * @param dueAfter once all of these are true of a batch, it must be used on that batch; empty: never due
 * @param action   what it does, given a batch and what earlier steps found out about it
 */
public record Tool(String name, String what, List<String> outcomes, List<Fact> needs, List<Fact> dueAfter,
                   Function<Input, Result> action) {

    /** "This tool ended this way", for the batch in question. */
    public record Fact(String tool, String outcome) { }

    /** @param shops the shops an earlier step found for the batch; they come from its result, never from the model */
    public record Input(String batch, List<String> shops) { }

    /**
     * @param outcome usually one of the tool's outcomes; anything else is a surprise to every plan
     * @param text    what happened, in words; the planner reads it, no rule does
     * @param shops   the shops it found, if finding them is its job
     * @param next    something this result itself calls for, perhaps on another batch, or null
     */
    public record Result(String outcome, String text, List<String> shops, Due next) {

        public Result(String outcome, String text) {
            this(outcome, text, List.of(), null);
        }
    }

    /** A tool that has to be used on a batch before the job can end. */
    public record Due(String tool, String batch) {

        boolean isIn(List<Step> steps) {
            return steps.stream().anyMatch(step -> step.tool().equals(tool) && step.batch().equals(batch));
        }

        /** True when it has been done, or is one of the steps still to come. */
        public boolean isMetBy(List<Finished> finished, List<Step> toCome) {
            return isIn(finished.stream().map(Finished::step).toList()) || isIn(toCome);
        }
    }
}
