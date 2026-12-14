package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;

/**
 * The head start an experienced on-call engineer has: before the lead's first model call, the harness looks up the
 * alerting service's mappings, its one-hop dependencies, notes from confirmed past incidents (hints, never conclusions)
 * and the recent changes, saves each lookup as evidence (author {@code harness}) and returns the block the context
 * puts after the stable instructions. Owned by WP-A; called once per investigation by WP-B's {@code prepare} path.
 */
public interface HeadStart {

    /** The preload block (plain text, evidence ids quoted) for this investigation's alerting service. */
    String build(ToolContext ctx, String service, String alertSummary);
}
