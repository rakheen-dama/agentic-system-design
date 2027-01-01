package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;

/** One of the versions: it plans until the sheet is closed. */
public interface Planner {

    Plan plan(Sheet sheet);
}
