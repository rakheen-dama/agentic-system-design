package com.agenticsystemdesign.planning.plan;

import java.util.List;

/**
 * Steps that {@link PlanValidator} accepted. Only the validator can make one (nothing outside this package can call the
 * constructor), and the desk takes the step it runs from nowhere else. So a step that runs was part of a plan whose
 * needs were met and whose ends were tied up, whoever wrote it.
 */
public final class ValidPlan {

    private final List<Step> steps;

    ValidPlan(List<Step> steps) {
        this.steps = List.copyOf(steps);
    }

    public List<Step> steps() {
        return steps;
    }

    public boolean isEmpty() {
        return steps.isEmpty();
    }

    /** The first step, in the plan's order, that waits for no other step of the plan. Without a cycle there is one. */
    public Step next() {
        List<String> toCome = steps.stream().map(Step::id).toList();
        return steps.stream().filter(step -> step.after().stream().noneMatch(toCome::contains)).findFirst()
                .orElseThrow(() -> new IllegalStateException("the plan has no steps left"));
    }

    /** What is left once {@link #next()} has ended as expected. Any other ending makes the whole rest worthless. */
    public ValidPlan rest() {
        Step done = next();
        return new ValidPlan(steps.stream().filter(step -> step != done).toList());
    }
}
