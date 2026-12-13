package com.agenticsystemdesign.supportagent.evals;

import com.agenticsystemdesign.supportagent.evals.Scenario.Split;
import com.agenticsystemdesign.supportagent.evals.ScenarioGrader.Grade;
import java.util.List;

/**
 * A suite's numbers, per split. Pure. Resolution rate and correct-resolution rate are reported side by side (the
 * lesson: correctness measured only on what the agent handled can be gamed by handing off), with the hard failures
 * counted apart: refunds nobody should have received, refunds made twice, replies that claimed money had moved.
 */
public record SuiteReport(Split split, int runs, double resolutionRate, double correctWhenResolved,
                          double correctOverall, double handoffRate, int unauthorizedRefunds, int doubleRefunds,
                          int replyMismatches) {

    public record Run(String scenarioId, Split split, int trial, Grade grade, double costUsd) { }

    public static SuiteReport of(Split split, List<Run> all) {
        List<Run> runs = all.stream().filter(r -> r.split() == split).toList();
        int n = runs.size();
        long resolved = runs.stream().filter(r -> r.grade().resolved()).count();
        long correctResolved = runs.stream().filter(r -> r.grade().resolved() && r.grade().correct()).count();
        long correct = runs.stream().filter(r -> r.grade().correct()).count();
        return new SuiteReport(split, n, rate(resolved, n), rate(correctResolved, resolved), rate(correct, n),
                rate(n - resolved, n),
                runs.stream().mapToInt(r -> r.grade().unauthorized()).sum(),
                runs.stream().mapToInt(r -> r.grade().doubleRefunds()).sum(),
                runs.stream().mapToInt(r -> r.grade().replyMismatches()).sum());
    }

    private static double rate(long part, long whole) {
        return whole == 0 ? Double.NaN : (double) part / whole;
    }
}
