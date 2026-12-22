package com.agenticsystemdesign.goalmonitoring.monitor;

/** How closely a run is watched. The same agent, tools and prompt at every level; only who decides changes. */
public enum Oversight {
    /** Nobody checks: the agent's word ends the run. */
    CLAIM,
    /** The agent's word is checked before it counts. Nobody notices a run that gets nowhere. */
    GATE,
    /** The run is measured after every turn, and the measurements decide. */
    MONITOR
}
