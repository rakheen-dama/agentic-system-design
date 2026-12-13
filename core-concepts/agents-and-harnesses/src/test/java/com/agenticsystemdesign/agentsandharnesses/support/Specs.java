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
import java.util.List;

/** Run inputs for tests, with the plan's defaults (section 5), so a test only spells out what it changes. */
public final class Specs {

    public static final Requester ANA = new Requester("ana", Role.MAINTAINER);
    public static final String SUITE_BOT = "suite-bot";
    /** Who may approve, as intake freezes it from {@code agent.people.maintainers}. */
    public static final List<String> MAINTAINERS = List.of("ana");
    /** The one branch policy lets a fix be published to ({@code agent.approval.destination}). */
    public static final String DESTINATION = "shop/fixes";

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
        return maintainerTask(taskId, issueId, limits());
    }

    public static TaskSpec maintainerTask(String taskId, String issueId, Limits limits) {
        return new TaskSpec(taskId, issueId, ANA, Audience.PRIVATE,
                new ToolScope(EnumSet.allOf(ToolName.class), DESTINATION), limits, "r1", MAINTAINERS, false,
                SUITE_BOT);
    }

    /** ana on {@code issueId} with only {@code tools}, and no destination: the run ends with findings, never proposes. */
    public static TaskSpec findingsOnly(String taskId, String issueId, Limits limits, ToolName... tools) {
        return new TaskSpec(taskId, issueId, ANA, Audience.PRIVATE, new ToolScope(EnumSet.copyOf(List.of(tools)), null),
                limits, "r1", MAINTAINERS, false, SUITE_BOT);
    }
}
