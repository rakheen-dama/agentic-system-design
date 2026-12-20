package com.agenticsystemdesign.planning.desk;

import com.agenticsystemdesign.planning.plan.Step;
import java.util.List;

/**
 * A plan the job once had, for people to read. Nothing runs from here.
 *
 * @param by      {@code model}, or {@code supplied} if the plan came with the job
 * @param why     what made this plan necessary
 * @param dropped the steps that were still to come when a result put an end to the plan
 */
public record PlanVersion(int number, String by, String why, String goal, List<Step> steps, List<Step> dropped) {

    PlanVersion endedWith(List<Step> dropped) {
        return new PlanVersion(number, by, why, goal, steps, dropped);
    }
}
