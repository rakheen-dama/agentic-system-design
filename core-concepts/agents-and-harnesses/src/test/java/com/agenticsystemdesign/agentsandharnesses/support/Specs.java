package com.agenticsystemdesign.agentsandharnesses.support;

import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Limits;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.Role;
import com.agenticsystemdesign.agentsandharnesses.contracts.TaskSpec;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import java.time.Duration;
import java.util.EnumSet;

/** Run inputs for tests, with the plan's defaults (section 5), so a test only spells out what it changes. */
public final class Specs {

    public static final Requester ANA = new Requester("ana", Role.MAINTAINER);
    public static final String SUITE_BOT = "suite-bot";

    private Specs() {
    }

    /** 20 turns, 3 / 4 minutes, $0.50, nudge 3, stop 5, repair 3, 1,024 reply tokens, 4 parallel reads, 7 days. */
    public static Limits limits() {
        return limits(20, 180, 240, 0.50);
    }

    public static Limits limits(int maxTurns, int softSeconds, int hardSeconds, double budgetUsd) {
        return new Limits(maxTurns, softSeconds, hardSeconds, budgetUsd, 3, 5, 3, 1024, 4,
                Duration.ofDays(7).toSeconds(), new Limits.Subagent(6, 0.3, 1200));
    }

    /** ana (a maintainer) on {@code issueId}, private, every tool a maintainer gets, proposing to shop/fixes. */
    public static TaskSpec maintainerTask(String taskId, String issueId) {
        return new TaskSpec(taskId, issueId, ANA, Audience.PRIVATE,
                new ToolScope(EnumSet.allOf(ToolName.class), "shop/fixes"), limits(), "r1", false, SUITE_BOT);
    }
}
