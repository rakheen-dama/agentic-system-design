package com.agenticsystemdesign.goalmonitoring.monitor;

import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement.Proof;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.Close;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.GoOn;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.HandOver;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.RefuseClaim;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.Stop;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.TellGaps;
import com.agenticsystemdesign.goalmonitoring.monitor.Intervention.UndoTurn;
import java.util.Optional;

/**
 * The rules, as a pure function of the measurements. The first that applies wins.
 *
 * <p>One count does the work: turns since the last new best. At {@code stallAfter} the agent is sent what the probe
 * found, at twice that the run is handed over, and the count can't reach the second without passing the first. So no
 * run is handed over for lack of progress unless its agent has been sent the probe's measurement since its last new
 * best. It describes the rota the agent was working on; the best one, which is handed over, can have other gaps.
 */
public final class Monitor {

    private Monitor() { }

    /** @param claimed whether the agent says it is done: that can get it an answer, never change what is measured */
    public static Intervention next(Oversight oversight, GoalContract contract, ProgressLedger ledger,
                                    boolean claimed) {
        boolean monitored = oversight == Oversight.MONITOR;
        boolean gated = oversight != Oversight.CLAIM;
        Measurement now = ledger.last();
        Optional<Proof> proof = now.proof();
        int stalled = ledger.turnsSinceBest();

        if (monitored && !now.brokenPromises().isEmpty()) {
            return new UndoTurn(now.brokenPromises());
        }
        if (gated && proof.isPresent()) {
            return new Close(proof.get());
        }
        if (monitored && stalled >= 2 * contract.stallAfter()) {
            return new HandOver("%d turns without a new best".formatted(stalled));
        }
        if (ledger.turns() >= contract.maxTurns()) {
            return new Stop("the limit of %d turns".formatted(contract.maxTurns()));
        }
        if (gated && claimed) {
            return new RefuseClaim();
        }
        if (monitored && stalled == contract.stallAfter()) {
            return new TellGaps(); // a claim on this very turn was answered with the same measurement, one rule up
        }
        return new GoOn();
    }
}
