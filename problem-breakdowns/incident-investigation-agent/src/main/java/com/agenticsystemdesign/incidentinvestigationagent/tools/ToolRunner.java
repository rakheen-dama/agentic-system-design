package com.agenticsystemdesign.incidentinvestigationagent.tools;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolCall;

/**
 * Runs one read-only tool call for one author. Guarantees (WP-A): deny by default per author kind; arguments
 * validated (catalog ids only); every result under its token cap with truncation declared; source text wrapped as
 * untrusted data; every result saved as evidence by the harness before the model sees it.
 */
public interface ToolRunner {

    ToolOutcome run(ToolContext ctx, ToolCall call);
}
