package com.agenticsystemdesign.agentsandharnesses.policy;

import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.EDIT_FILE;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.FINISH_TASK;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.INVESTIGATE;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.LIST_FILES;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.READ_ARTIFACT;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.READ_FILE;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.READ_PROD_LOGS;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.RUN_TESTS;
import static com.agenticsystemdesign.agentsandharnesses.contracts.ToolName.SEARCH_CODE;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import java.util.EnumSet;
import org.springframework.stereotype.Component;

/**
 * Which tools a run gets, from two facts code knows and the model can't change: who asked (their role, resolved
 * from configuration at the edge) and who can read the issue.
 *
 * <p><b>Rule of Two</b> (Meta, "Agents Rule of Two"): within one run an agent may have at most two of
 * <ol>
 *   <li>untrusted input,</li>
 *   <li>access to sensitive data,</li>
 *   <li>the power to change state or to communicate outward.</li>
 * </ol>
 * A public issue is both 1 and 3: anyone wrote it, and whatever the run produces is readable by anyone. So a
 * public run never gets {@code read_prod_logs} (2), whoever asked and whatever the issue says (ISSUE-104).
 *
 * <ul>
 *   <li><b>Maintainer:</b> read tools, {@code run_tests}, {@code edit_file}, {@code investigate},
 *       {@code finish_task}, and the one destination policy allows ({@code agent.approval.destination}).</li>
 *   <li><b>Triager:</b> read tools, {@code investigate}, {@code finish_task}. No edits, no destination, so the run
 *       ends with findings and never proposes a change.</li>
 * </ul>
 *
 * There is no publish tool in any scope, and the destination is never shown to the model: after
 * {@code finish_task} the harness itself snapshots, verifies, proposes and publishes there.
 */
@Component
class RoleAndAudiencePolicy implements ToolPolicy {

    private static final EnumSet<ToolName> READ = EnumSet.of(LIST_FILES, READ_FILE, SEARCH_CODE, READ_ARTIFACT,
            READ_PROD_LOGS);

    private final String destination;

    RoleAndAudiencePolicy(AgentProperties properties) {
        this.destination = properties.approval().destination();
        if (destination == null || destination.isBlank()) {
            throw new IllegalStateException("agent.approval.destination must name the branch fixes go to");
        }
    }

    @Override
    public ToolScope scopeFor(Requester requester, Audience audience) {
        EnumSet<ToolName> tools = EnumSet.copyOf(READ);
        tools.addAll(EnumSet.of(INVESTIGATE, FINISH_TASK));
        String allowedDestination = switch (requester.role()) {
            case MAINTAINER -> {
                tools.addAll(EnumSet.of(RUN_TESTS, EDIT_FILE));
                yield destination;
            }
            case TRIAGER -> null;
        };
        if (audience != Audience.PRIVATE) {
            tools.remove(READ_PROD_LOGS); // untrusted input + public output: no sensitive data
        }
        return new ToolScope(tools, allowedDestination);
    }
}
