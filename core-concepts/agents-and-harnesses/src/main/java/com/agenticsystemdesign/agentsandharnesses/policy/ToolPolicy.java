package com.agenticsystemdesign.agentsandharnesses.policy;

import com.agenticsystemdesign.agentsandharnesses.contracts.Audience;
import com.agenticsystemdesign.agentsandharnesses.contracts.Requester;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolName;
import com.agenticsystemdesign.agentsandharnesses.contracts.ToolScope;
import java.util.EnumSet;

/**
 * Seam between the policy (WP3) and intake (WP6): which tools a run gets, decided by code from who asked and who can
 * read the issue, once, at intake. Nothing the model reads can change it.
 */
public interface ToolPolicy {

    /** The scope frozen into the run's {@code TaskSpec}. */
    ToolScope scopeFor(Requester requester, Audience audience);

    /**
     * A subagent's scope: the parent's read-only tools, no destination. Pure, so the workflow may call it.
     */
    static ToolScope forSubagent(ToolScope parent) {
        EnumSet<ToolName> readOnly = EnumSet.of(ToolName.LIST_FILES, ToolName.READ_FILE, ToolName.SEARCH_CODE,
                ToolName.READ_ARTIFACT, ToolName.READ_PROD_LOGS);
        readOnly.retainAll(parent.tools());
        return new ToolScope(readOnly, null);
    }
}
