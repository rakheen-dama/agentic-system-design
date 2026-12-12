package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * The tools a run may use, computed once by code at intake from the requester and the audience, then frozen in the
 * workflow input. The model is offered only these; the workflow refuses any other call before scheduling it.
 *
 * @param tools       iterates in declaration order, so tool definitions (part of the stable prompt prefix) come
 *                    out in the same order on every turn and every worker
 * @param destination the branch a verified, approved change may be published to, or null when this run may not
 *                    propose changes at all (triagers, subagents)
 */
public record ToolScope(Set<ToolName> tools, String destination) {

    public ToolScope {
        tools = tools == null || tools.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(tools));
    }

    public boolean allows(ToolName tool) {
        return tools.contains(tool);
    }

    /** Whether a finished run goes on to snapshot, verify and propose. */
    public boolean mayPropose() {
        return destination != null;
    }
}
