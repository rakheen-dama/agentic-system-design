package com.agenticsystemdesign.agentsandharnesses.run;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import io.temporal.activity.ActivityInterface;

/**
 * The settings the run's workflows need that {@code TaskSpec} doesn't carry. Each workflow reads them through a
 * local activity as its first step, so they are recorded in its history: a config change made while a run waits
 * for a week can't make its replay diverge, because the replay reads the recorded value, not the config. (Temporal
 * advises this over injecting config into workflow instances.)
 *
 * @param maxParallelTools         read-only calls of one turn that run as parallel activities at once
 * @param approvalTimeoutSeconds   how long a proposal waits for a maintainer
 * @param suiteBot                 the suite's approver, accepted only on eval runs
 * @param subagentMaxTurns         the subagent's turn cap
 * @param subagentBudgetShare      share of the parent's remaining budget a subagent may spend
 * @param subagentFindingsMaxChars the longest findings a subagent may return
 */
public record RunSettings(int maxParallelTools, long approvalTimeoutSeconds, String suiteBot, int subagentMaxTurns,
                          double subagentBudgetShare, int subagentFindingsMaxChars) {

    public static RunSettings from(AgentProperties properties) {
        return new RunSettings(properties.tools().maxParallel(), properties.approval().timeout().toSeconds(),
                properties.people().suiteBot(), properties.subagent().maxTurns(),
                properties.subagent().budgetShare(), properties.subagent().findingsMaxChars());
    }

    /** The local activity that hands the settings to a workflow (and so into its history). */
    @ActivityInterface(namePrefix = "Run")
    public interface Source {

        RunSettings settings();
    }
}
