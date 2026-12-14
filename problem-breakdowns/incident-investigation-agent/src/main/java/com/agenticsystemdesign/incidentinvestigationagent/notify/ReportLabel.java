package com.agenticsystemdesign.incidentinvestigationagent.notify;

/**
 * How sure the report is: LIKELY needs a SUPPORTED verdict (a database check), INCOMPLETE is the hard limit's. The
 * report's first line is {@link #line()}, written by code: no model's prose can change it.
 */
public enum ReportLabel {
    LIKELY("LIKELY cause (verified by an independent check)"),
    SUSPECTED("SUSPECTED cause (not verified)"),
    UNRESOLVED("UNRESOLVED (no cause established)"),
    INCOMPLETE("INCOMPLETE (stopped at a hard limit; what was found before it)");

    private final String line;

    ReportLabel(String line) {
        this.line = line;
    }

    public String line() {
        return "*Report: " + line + "*";
    }
}
