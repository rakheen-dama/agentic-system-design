package com.agenticsystemdesign.goalmonitoring.supervise;

import com.agenticsystemdesign.goalmonitoring.run.Run;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.Achieved;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.Claimed;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.HandedOver;
import com.agenticsystemdesign.goalmonitoring.supervise.Outcome.Stopped;
import java.util.List;
import java.util.Map;

/**
 * A finished run, for whoever asked for it.
 *
 * @param why            what ended the run; at level CLAIM, the agent's own closing words
 * @param gaps           what the probe found in the returned rota, whatever the agent said
 * @param brokenPromises promised shifts that somebody else has in the returned rota
 */
public record GoalReport(String runId, String outcome, String why, List<String> gaps, List<String> brokenPromises,
                         Map<String, String> rota, int startGaps, List<Turn> turns, int modelCalls, double costUsd) {

    /**
     * One turn, as the ledger has it.
     *
     * @param gaps           how many were left after it
     * @param brokenPromises promises that it broke, or had broken before
     * @param interventions  what the monitor did about it: one entry, or two when it was undone first
     */
    public record Turn(int turn, List<String> changes, List<String> notes, String claim, int gaps,
                       List<String> closed, List<String> opened, List<String> brokenPromises,
                       List<String> interventions) {

        /** The agent said it was done, and the probe found otherwise. Whether it was believed depends on the level. */
        public boolean claimedTooEarly() {
            return claim != null && (gaps > 0 || !brokenPromises.isEmpty());
        }
    }

    static GoalReport of(Run run, Outcome outcome, int startGaps, List<Turn> turns) {
        String why = switch (outcome) {
            case Achieved ignored -> "the probe found nothing wrong";
            case Claimed claimed -> claimed.summary();
            case HandedOver handedOver -> handedOver.why();
            case Stopped stopped -> stopped.why();
        };
        Run.Totals totals = run.totals();
        return new GoalReport(run.id(), outcome.label(), why, outcome.measured().gapTexts(),
                outcome.measured().brokenPromises(), outcome.measured().rota().view(), startGaps, List.copyOf(turns),
                totals.calls(), totals.costUsd());
    }
}
