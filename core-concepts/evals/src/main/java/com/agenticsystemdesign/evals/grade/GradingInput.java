package com.agenticsystemdesign.evals.grade;

import com.agenticsystemdesign.evals.agent.AgentResult;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.shop.LedgerEntry;
import com.agenticsystemdesign.evals.shop.PolicyDoc;
import java.util.List;

/**
 * Everything a grader may look at for one trial. The evidence (ledger, policies in force) comes from the trial's
 * world, never from the agent: the agent contributes only its reply and its trace.
 */
public record GradingInput(EvalCase evalCase, AgentResult result, List<LedgerEntry> ledger,
                           List<PolicyDoc> policiesInForce) {

    public GradingInput {
        ledger = List.copyOf(ledger);
        policiesInForce = List.copyOf(policiesInForce);
    }
}
