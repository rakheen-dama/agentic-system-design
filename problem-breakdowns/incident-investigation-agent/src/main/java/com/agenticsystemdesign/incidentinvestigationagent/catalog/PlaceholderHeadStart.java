package com.agenticsystemdesign.incidentinvestigationagent.catalog;

import com.agenticsystemdesign.incidentinvestigationagent.tools.ToolContext;
import org.springframework.stereotype.Component;

/** WP0 placeholder: the alert only. WP-A replaces it with mappings, dependencies, notes and recent changes. */
@Component
public class PlaceholderHeadStart implements HeadStart {

    @Override
    public String build(ToolContext ctx, String service, String alertSummary) {
        return "Alert on " + service + ": " + alertSummary;
    }
}
