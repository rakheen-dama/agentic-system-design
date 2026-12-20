package com.agenticsystemdesign.goalmonitoring.goal;

import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios.Scenario;
import java.util.List;
import java.util.Map;

/**
 * What counts as done, what must never change on the way, and how long a run may go on without getting anywhere. All
 * of it is fixed before the first turn. The agent reads a rendering of it and has no tool that leads back here.
 *
 * @param maxShifts  the most shifts one volunteer may have
 * @param promises   shift to volunteer: these must not change
 * @param maxTurns   the last resort
 * @param stallAfter turns without a new best until the agent is told what is wrong; after twice as many it is stopped
 */
public record GoalContract(Festival festival, int maxShifts, Map<String, String> promises, int maxTurns,
                           int stallAfter) {

    public GoalContract {
        promises = Map.copyOf(promises);
    }

    public static GoalContract of(Scenario scenario) {
        return new GoalContract(scenario.festival(), 2, scenario.promises(), 14, 3);
    }

    /** The promised shifts in their usual order. */
    public List<String> promisedShifts() {
        return festival.shiftIds().stream().filter(promises::containsKey).toList();
    }

    /** The promised shifts that somebody else has, or nobody. */
    public List<String> brokenBy(Rota rota) {
        return promisedShifts().stream().filter(shift -> !promises.get(shift).equals(rota.on(shift))).toList();
    }

    /** A run can't be held to a promise that was broken before it began. */
    public void checkStart(Rota start) {
        if (!brokenBy(start).isEmpty()) {
            throw new IllegalArgumentException("the start already breaks a promise: " + brokenBy(start));
        }
    }
}
