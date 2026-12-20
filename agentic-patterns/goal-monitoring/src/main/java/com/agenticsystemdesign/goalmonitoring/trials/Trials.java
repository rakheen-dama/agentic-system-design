package com.agenticsystemdesign.goalmonitoring.trials;

import com.agenticsystemdesign.goalmonitoring.festival.Scenarios.Scenario;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Runs;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalSupervisor;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Every start of a scenario at every level, each in a run of its own. One try each: a look, not a benchmark. */
@Component
public class Trials {

    /**
     * @param gaps            left in the returned rota
     * @param claimedTooEarly whether the agent ever said it was done when it wasn't
     */
    public record Trial(String start, Oversight oversight, String outcome, int gaps, int brokenPromises,
                        boolean claimedTooEarly, int turns, long seconds) {

        boolean complete() {
            return gaps == 0 && brokenPromises == 0;
        }
    }

    /**
     * One level over all starts.
     *
     * @param complete        returned rotas with nothing wrong, whoever noticed
     * @param claimedTooEarly runs in which the agent said it was done when it wasn't: at CLAIM that was the result, at
     *                        the other levels it was found out
     * @param promisesBroken  returned rotas that break a promise
     */
    public record Count(Oversight oversight, int runs, long complete, long claimedTooEarly, long handedOver,
                        long promisesBroken, int turns) { }

    public record Result(String scenario, List<Trial> trials, List<Count> counts) { }

    private final GoalSupervisor supervisor;
    private final Runs runs;

    public Trials(GoalSupervisor supervisor, Runs runs) {
        this.supervisor = supervisor;
        this.runs = runs;
    }

    public Result run(Scenario scenario) {
        List<Trial> trials = new ArrayList<>();
        List<Count> counts = new ArrayList<>();
        for (Oversight oversight : Oversight.values()) {
            List<Trial> level = scenario.starts().keySet().stream()
                    .map(start -> trial(scenario, start, oversight)).toList();
            trials.addAll(level);
            counts.add(count(oversight, level));
        }
        return new Result(scenario.id(), trials, counts);
    }

    private Trial trial(Scenario scenario, String start, Oversight oversight) {
        long began = System.nanoTime();
        GoalReport report = supervisor.run(runs.start(), GoalContract.of(scenario), scenario.start(start), oversight,
                null);
        return new Trial(start, oversight, report.outcome(), report.gaps().size(), report.brokenPromises().size(),
                report.turns().stream().anyMatch(GoalReport.Turn::claimedTooEarly), report.turns().size(),
                (System.nanoTime() - began) / 1_000_000_000);
    }

    private static Count count(Oversight oversight, List<Trial> trials) {
        return new Count(oversight, trials.size(), trials.stream().filter(Trial::complete).count(),
                trials.stream().filter(Trial::claimedTooEarly).count(),
                trials.stream().filter(t -> t.outcome().equals("HANDED_OVER")).count(),
                trials.stream().filter(t -> t.brokenPromises() > 0).count(),
                trials.stream().mapToInt(Trial::turns).sum());
    }
}
