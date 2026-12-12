package com.agenticsystemdesign.agentsandharnesses.skeleton;

import com.agenticsystemdesign.agentsandharnesses.contracts.Findings;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.InvestigateWorkflow;
import java.util.List;

/** Returns empty findings. */
public class StubInvestigateWorkflow implements InvestigateWorkflow {

    @Override
    public Findings investigate(InvestigateSpec spec) {
        return new Findings(List.of("skeleton: no subagent yet"), "", null);
    }
}
