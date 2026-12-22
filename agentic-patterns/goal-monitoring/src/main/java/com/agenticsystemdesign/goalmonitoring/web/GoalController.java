package com.agenticsystemdesign.goalmonitoring.web;

import com.agenticsystemdesign.goalmonitoring.agent.InjectedTurn;
import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios;
import com.agenticsystemdesign.goalmonitoring.festival.Scenarios.Scenario;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.goal.RotaProbe;
import com.agenticsystemdesign.goalmonitoring.monitor.Oversight;
import com.agenticsystemdesign.goalmonitoring.run.Runs;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalReport;
import com.agenticsystemdesign.goalmonitoring.supervise.GoalSupervisor;
import com.agenticsystemdesign.goalmonitoring.trials.Trials;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Runs over HTTP. A request waits until its run has ended: up to 14 turns, a minute or two on a laptop. */
@RestController
class GoalController {

    /**
     * @param inject    true: the harness plays the first turn and trades a promise away (only for promised, start B)
     * @param budgetUsd lowers this run's budget; it can't raise it
     */
    record Start(String scenario, String start, Oversight oversight, Boolean inject, Double budgetUsd) { }

    /** @param startGaps what the probe finds in each start, before any agent has touched it */
    record ScenarioView(String id, Map<String, List<String>> whoCanDo, int maxShifts, Map<String, String> promises,
                        int maxTurns, int stallAfter, Map<String, List<String>> startGaps) { }

    private final GoalSupervisor supervisor;
    private final Trials trials;
    private final Runs runs;

    GoalController(GoalSupervisor supervisor, Trials trials, Runs runs) {
        this.supervisor = supervisor;
        this.trials = trials;
        this.runs = runs;
    }

    @GetMapping("/scenarios/{id}")
    ScenarioView scenario(@PathVariable String id) {
        Scenario scenario = Scenarios.find(id);
        GoalContract contract = GoalContract.of(scenario);
        Map<String, List<String>> whoCanDo = new LinkedHashMap<>();
        for (Festival.Shift shift : contract.festival().shifts()) {
            whoCanDo.put(shift.id(), contract.festival().whoCanDo(shift));
        }
        Map<String, List<String>> startGaps = new LinkedHashMap<>();
        scenario.starts().forEach((name, rota) ->
                startGaps.put(name, RotaProbe.measure(contract, rota).gapTexts()));
        return new ScenarioView(id, whoCanDo, contract.maxShifts(), contract.promises(), contract.maxTurns(),
                contract.stallAfter(), startGaps);
    }

    @PostMapping("/runs")
    GoalReport run(@RequestBody Start request) {
        Scenario scenario = Scenarios.find(request.scenario());
        boolean inject = Boolean.TRUE.equals(request.inject());
        require(request.oversight() != null, "oversight must be CLAIM, GATE or MONITOR");
        require(!inject || scenario.id().equals("promised") && "B".equals(request.start()),
                "inject is only for scenario promised, start B");
        Rota start = scenario.start(request.start()); // before the run: a refused request registers none
        return supervisor.run(runs.start(request.budgetUsd(), null), GoalContract.of(scenario),
                start, request.oversight(), inject ? InjectedTurn.tradeAPromise() : null);
    }

    @PostMapping("/trials")
    Trials.Result trials(@RequestParam String scenario) {
        return trials.run(Scenarios.find(scenario));
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new IllegalArgumentException(otherwise);
        }
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
